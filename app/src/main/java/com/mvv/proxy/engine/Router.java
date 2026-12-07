package com.mvv.proxy.engine;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Правила маршрутизации. Логика совпадает с decide() из core.js, чтобы окно и движок не расходились. */
public final class Router {
    private static final Pattern LOCAL_SUFFIX = Pattern.compile("\\.(localhost|local|lan|internal|localdomain)$");
    private static final Pattern IPV4 = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)\\.(\\d+)$");

    private Router() {}

    static String clean(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.startsWith("[")) h = h.substring(1);
        if (h.endsWith("]")) h = h.substring(0, h.length() - 1);
        return h;
    }

    static boolean listed(String host, List<String> sites) {
        for (String raw : sites) {
            String d = clean(raw);
            if (host.equals(d) || host.endsWith("." + d)) return true;
        }
        return false;
    }

    static boolean isLocalName(String host) {
        if (host.equals("localhost") || LOCAL_SUFFIX.matcher(host).find() || host.endsWith(".home.arpa")) return true;
        if (host.indexOf(':') >= 0) return host.equals("::1") || host.matches("^f[cd].*") || host.matches("^fe[89ab].*");
        if (host.indexOf('.') < 0) return true;
        Matcher m = IPV4.matcher(host);
        if (!m.matches()) return false;
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
        return isLocalOctets(a, b);
    }

    private static boolean isLocalOctets(int a, int b) {
        return a == 10 || a == 127 || (a == 169 && b == 254) || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168) || (a == 100 && b >= 64 && b <= 127);
    }

    static boolean isLocalIp(int ip) { return isLocalOctets(ip >>> 24, (ip >>> 16) & 0xff); }

    /** true — домен должен идти через прокси. */
    public static boolean proxyForHost(String rawHost, Config c) {
        String host = clean(rawHost);
        if ("selected".equals(c.mode)) return listed(host, c.sites);
        if ("except".equals(c.mode) && listed(host, c.sites)) return false;
        if (c.bypassLocal && isLocalName(host)) return false;
        return true;
    }

    /** Подключение по голому IP (приложение не спрашивало DNS): домен неизвестен, список применить нельзя. */
    static boolean proxyForIp(int ip, Config c) {
        if (c == null || "selected".equals(c.mode)) return false;
        return !(c.bypassLocal && isLocalIp(ip));
    }
}
