package com.mvv.proxy;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.VpnService;

import org.amnezia.awg.backend.GoBackend;
import org.amnezia.awg.backend.Tunnel;
import org.amnezia.awg.config.Config;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Thin Proxya adapter for the upstream AmneziaWG 3.1 Go backend.
 *
 * The proxy engine and AmneziaWG are mutually exclusive VPN sessions. This
 * controller stops the legacy proxy VpnService before bringing AWG up.
 */
final class AwgTunnelController {
    private static final String TUNNEL_NAME = "proxya-awg";
    private static final Object LOCK = new Object();

    private static GoBackend backend;
    private static Tunnel tunnel;
    private static boolean up;

    private AwgTunnelController() { }

    static boolean isRunning() {
        synchronized (LOCK) {
            return up;
        }
    }

    static String engineVersion(Context context) {
        synchronized (LOCK) {
            if (backend == null) backend = new GoBackend(context.getApplicationContext());
            try {
                return backend.getVersion();
            } catch (Exception e) {
                return "unknown";
            }
        }
    }

    /**
     * Starts an imported AWG 3.1 config. If selectedOnly is true, the VPN is
     * deliberately refused when the selected-app list is empty or invalid.
     */
    static void start(Context context, String rawConfig,
                      boolean selectedOnly, List<String> selectedApps) throws Exception {
        if (rawConfig == null || rawConfig.trim().isEmpty())
            throw new IllegalArgumentException("Конфигурация AmneziaWG не задана");

        Context app = context.getApplicationContext();
        if (VpnService.prepare(app) != null)
            throw new IllegalStateException("Сначала требуется разрешение Android на VPN");

        List<String> apps = validateApps(app, selectedOnly, selectedApps);
        String configText = applyApplicationPolicy(rawConfig, selectedOnly, apps);
        Config parsed = Config.parse(new ByteArrayInputStream(
                configText.getBytes(StandardCharsets.UTF_8)));

        synchronized (LOCK) {
            stopLegacyProxy(app);
            if (backend == null) backend = new GoBackend(app);
            if (tunnel == null) {
                tunnel = new Tunnel() {
                    @Override public String getName() { return TUNNEL_NAME; }
                    @Override public void onStateChange(State state) {
                        synchronized (LOCK) { up = state == State.UP; }
                        ProxyVpnService.addLog("AmneziaWG: " + state);
                    }
                };
            }
            if (up) backend.setState(tunnel, Tunnel.State.DOWN, null);
            backend.setState(tunnel, Tunnel.State.UP, parsed);
            up = true;
            ProxyVpnService.addLog("AmneziaWG включён. Движок: " + backend.getVersion());
        }
    }

    static void stop() throws Exception {
        synchronized (LOCK) {
            if (backend != null && tunnel != null && up) {
                backend.setState(tunnel, Tunnel.State.DOWN, null);
            }
            up = false;
        }
    }

    private static List<String> validateApps(Context context, boolean selectedOnly,
                                             List<String> selectedApps) throws Exception {
        if (!selectedOnly) return new ArrayList<>();
        Set<String> unique = new LinkedHashSet<>();
        if (selectedApps != null) unique.addAll(selectedApps);
        unique.remove(context.getPackageName());
        if (unique.isEmpty())
            throw new IllegalArgumentException(
                    "Список приложений пуст. VPN не запущен, чтобы случайно не включить все приложения.");
        for (String packageName : unique) {
            if (packageName == null || packageName.trim().isEmpty())
                throw new IllegalArgumentException("В списке есть пустое имя приложения");
            try {
                context.getPackageManager().getApplicationInfo(packageName, 0);
            } catch (PackageManager.NameNotFoundException e) {
                throw new IllegalArgumentException(
                        "Выбранное приложение больше не установлено: " + packageName, e);
            }
        }
        return new ArrayList<>(unique);
    }

    private static String applyApplicationPolicy(String rawConfig, boolean selectedOnly,
                                                 List<String> selectedApps) {
        StringBuilder out = new StringBuilder();
        boolean inInterface = false;
        boolean inserted = false;
        String[] lines = rawConfig.replace("\r", "").split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.equalsIgnoreCase("[Interface]")) inInterface = true;
            if (trimmed.equalsIgnoreCase("[Peer]") && inInterface && !inserted) {
                appendAppPolicy(out, selectedOnly, selectedApps);
                inserted = true;
                inInterface = false;
            }
            if (inInterface && (trimmed.regionMatches(true, 0, "IncludedApplications", 0, 20)
                    || trimmed.regionMatches(true, 0, "ExcludedApplications", 0, 20))) {
                continue;
            }
            out.append(line).append('\n');
        }
        if (!inserted) appendAppPolicy(out, selectedOnly, selectedApps);
        return out.toString();
    }

    private static void appendAppPolicy(StringBuilder out, boolean selectedOnly,
                                        List<String> selectedApps) {
        if (selectedOnly && !selectedApps.isEmpty()) {
            out.append("IncludedApplications = ");
            for (int i = 0; i < selectedApps.size(); i++) {
                if (i > 0) out.append(", ");
                out.append(selectedApps.get(i));
            }
            out.append('\n');
        }
    }

    private static void stopLegacyProxy(Context context) throws InterruptedException {
        if (!ProxyVpnService.running && !ProxyVpnService.starting) return;
        Intent stop = new Intent(context, ProxyVpnService.class)
                .setAction(ProxyVpnService.ACTION_STOP);
        context.startService(stop);
        long deadline = System.currentTimeMillis() + 5000L;
        while ((ProxyVpnService.running || ProxyVpnService.starting)
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L);
        }
        if (ProxyVpnService.running || ProxyVpnService.starting)
            throw new IllegalStateException("Не удалось остановить предыдущий VPN-сеанс");
    }
}
