package com.mvv.proxy;

import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import com.mvv.proxy.engine.Config;
import com.mvv.proxy.engine.Protector;
import com.mvv.proxy.engine.TunEngine;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

public class ProxyVpnService extends VpnService implements Protector, TunEngine.Log {
    static final String ACTION_START = "com.mvv.proxy.START";
    static final String ACTION_STOP = "com.mvv.proxy.STOP";

    static volatile boolean running;
    private static final StringBuilder LOG = new StringBuilder();

    static synchronized void addLog(String m) {
        LOG.append(m).append('\n');
        if (LOG.length() > 20000) LOG.delete(0, LOG.length() - 15000);
    }

    static synchronized String getLog() {
        return LOG.toString();
    }

    private volatile ParcelFileDescriptor tun;
    private volatile TunEngine engine;
    static volatile boolean starting;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopVpn();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running && !starting) {
            starting = true;
            ProxyTileService.requestUpdate(this);
            Thread t = new Thread(new Runnable() {
                @Override public void run() { runVpn(); }
            }, "mvv-vpn");
            t.setDaemon(true);
            t.start();
        }
        return START_NOT_STICKY;
    }

    private void runVpn() {
        try {
            Config cfg = Prefs.load(this);
            if (Servers.migrationPending()) {
                addLog("Подключение заблокировано: не удалось зашифровать старые учётные данные.");
                return;
            }
            if (cfg.server != null) {
                cfg.server.addr = pickV4(cfg.server.host);   // до включения VPN
            }
            List<InetAddress> dns = systemDns();

            Builder b = new Builder();
            b.setSession("Proxya");
            b.addAddress("10.8.0.2", 32);
            b.addRoute("0.0.0.0", 0);
            b.addAddress("fd00:8::2", 128);          // IPv6 заводим в туннель, движок его отбрасывает,
            b.addRoute("::", 0);                      // и приложения переходят на IPv4 (без утечек)
            b.addDnsServer("10.8.0.1");
            b.setMtu(1500);
            b.setBlocking(true);
            int allowed = 0;
            if (Prefs.appsOnly(this)) {
                List<String> selectedApps = Prefs.apps(this);
                if (selectedApps.isEmpty()) {
                    addLog("Раздельное туннелирование не запущено: выберите хотя бы одно приложение.");
                    return;
                }
                for (String pkg : selectedApps) {
                    try { b.addAllowedApplication(pkg); allowed++; } catch (Exception ignored) { /* приложение удалено */ }
                }
                if (allowed == 0) {
                    addLog("Раздельное туннелирование не запущено: выбранные приложения больше не установлены.");
                    return;
                }
            }
            if (allowed > 0) {
                selfExcluded = true;   // само приложение не в списке — через туннель не идёт
                addLog("Через VPN идут только выбранные приложения: " + allowed);
            } else {
                try { b.addDisallowedApplication(getPackageName()); selfExcluded = true; } catch (Exception ignored) { /* не критично */ }
            }

            ParcelFileDescriptor fd = b.establish();
            if (fd == null) {
                addLog("Не удалось создать VPN (нет разрешения?)");
                return;
            }
            tun = fd;

            TunEngine e = new TunEngine(new FileInputStream(fd.getFileDescriptor()),
                    new FileOutputStream(fd.getFileDescriptor()), this, this);
            e.setConfig(cfg);
            e.setDnsServers(dns);
            engine = e;
            running = true;
            starting = false;
            ProxyTileService.requestUpdate(this);
            addLog(cfg.server == null
                    ? "VPN включён. Прокси не задан — весь трафик идёт напрямую."
                    : "VPN включён. Прокси: " + cfg.server.scheme + "://" + cfg.server.host + ":" + cfg.server.port
                      + ", режим: " + cfg.mode);
            watchNetworks();
            e.run();   // блокируется, пока туннель не закроют
        } catch (Exception e) {
            addLog("Ошибка: " + e);
        } finally {
            stopVpn();
            stopSelf();
        }
    }

    private static InetAddress pickV4(String host) throws IOException {
        InetAddress[] all = InetAddress.getAllByName(host);
        for (InetAddress a : all) if (a instanceof Inet4Address) return a;
        return all[0];
    }

    /** DNS-серверы основной (не VPN) сети: Wi-Fi предпочтительнее мобильной, проверенная — предпочтительнее. */
    private List<InetAddress> systemDns() {
        List<InetAddress> list = new ArrayList<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network best = null;
            int bestScore = -1;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
                int score = (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? 2 : 0)
                        + (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? 1 : 0);
                if (score > bestScore) { best = n; bestScore = score; }
            }
            LinkProperties lp = best == null ? null : cm.getLinkProperties(best);
            if (lp != null) {
                for (InetAddress a : lp.getDnsServers()) if (a instanceof Inet4Address) list.add(a);
            }
        } catch (Exception ignored) { /* возьмём запасные */ }
        if (list.isEmpty()) {
            try {
                list.add(InetAddress.getByAddress(new byte[]{8, 8, 8, 8}));
                list.add(InetAddress.getByAddress(new byte[]{1, 1, 1, 1}));
            } catch (IOException ignored) { /* невозможно для 4 байт */ }
        }
        return list;
    }

    private volatile ConnectivityManager.NetworkCallback netCb;

    /** При смене сети (Wi-Fi ↔ мобильная, разрыв и возврат) обновляем DNS движка. */
    private void watchNetworks() {
        try {
            final ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkRequest req = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build();
            ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                private void refresh() {
                    TunEngine e = engine;
                    if (e != null) e.setDnsServers(systemDns());
                }
                @Override public void onAvailable(Network n) { addLog("Сеть изменилась, DNS обновлён."); refresh(); }
                @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) { refresh(); }
                @Override public void onLost(Network n) { addLog("Связь потеряна. Соединения через прокси блокируются, пока она не вернётся."); refresh(); }
            };
            cm.registerNetworkCallback(req, cb);
            netCb = cb;
        } catch (Exception e) {
            addLog("Слежение за сетью не включено: " + e);
        }
    }

    private synchronized void stopVpn() {
        boolean was = running || tun != null;
        running = false;
        starting = false;
        TunEngine e = engine;
        engine = null;
        if (e != null) e.stop();
        ConnectivityManager.NetworkCallback cb = netCb;
        netCb = null;
        if (cb != null) {
            try {
                ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(cb);
            } catch (Exception ignored) { /* уже снят */ }
        }
        ParcelFileDescriptor t = tun;
        tun = null;
        if (t != null) {
            try { t.close(); } catch (IOException ignored) { /* уже закрыт */ }
        }
        if (was) addLog("VPN выключен.");
        ProxyTileService.requestUpdate(this);
    }

    @Override public void onRevoke() { stopVpn(); super.onRevoke(); }

    @Override public void onDestroy() { stopVpn(); super.onDestroy(); }

    /* Protector */

    private volatile boolean selfExcluded;

    @Override public void guard(Socket s) throws IOException {
        if (!s.isBound()) s.bind(new InetSocketAddress(0));   // создаёт сокет, иначе protect() видит пустой дескриптор
        if (!protect(s) && !selfExcluded) throw new IOException("protect(Socket) не удался");
    }

    @Override public void guard(DatagramSocket d) throws IOException {
        if (!d.isBound()) d.bind(new InetSocketAddress(0));
        if (!protect(d) && !selfExcluded) throw new IOException("protect(DatagramSocket) не удался");
    }

    /* TunEngine.Log */

    @Override public void log(String message) { addLog(message); }
}
