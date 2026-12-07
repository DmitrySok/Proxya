package com.mvv.proxy;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.util.Locale;

/** Определение страны по IP сервера через HTTPS-сервисы (в них уходит только IP сервера). */
final class GeoIp {
    private GeoIp() {}

    /** Блокирующий вызов — запускать только в фоне. Возвращает код страны или null. */
    static String lookup(String host) {
        try {
            InetAddress[] all = InetAddress.getAllByName(host);
            InetAddress pick = all[0];
            for (InetAddress a : all) if (a instanceof Inet4Address) { pick = a; break; }
            String ip = pick.getHostAddress();
            if (ip.indexOf(':') >= 0) ip = "[" + ip + "]";

            String code = null;
            try {
                JSONObject j = new JSONObject(get("https://ipwho.is/" + ip));
                if (j.optBoolean("success", false)) code = j.optString("country_code", null);
            } catch (Exception ignored) { /* пробуем запасной сервис */ }
            if (!valid(code)) {
                try {
                    JSONObject j = new JSONObject(get("https://api.country.is/" + ip));
                    code = j.optString("country", null);
                } catch (Exception ignored) { /* не вышло */ }
            }
            return valid(code) ? code.toUpperCase(Locale.ROOT) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean valid(String code) {
        if (code == null || code.length() != 2) return false;
        for (int i = 0; i < 2; i++) {
            char ch = Character.toUpperCase(code.charAt(i));
            if (ch < 'A' || ch > 'Z') return false;
        }
        return true;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        c.setRequestProperty("User-Agent", "ProxyVpn/1.0");
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[2048];
            int n, total = 0;
            while ((n = in.read(b)) > 0 && total < 16384) { o.write(b, 0, n); total += n; }
            return o.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    static String flag(String code) {
        if (!valid(code)) return "🌐";
        code = code.toUpperCase(Locale.ROOT);
        int base = 0x1F1E6;
        return new String(Character.toChars(base + code.charAt(0) - 'A'))
                + new String(Character.toChars(base + code.charAt(1) - 'A'));
    }

    static String countryName(String code) {
        String n = new Locale("", code).getDisplayCountry(new Locale("ru"));
        return n == null || n.isEmpty() ? code : n;
    }
}
