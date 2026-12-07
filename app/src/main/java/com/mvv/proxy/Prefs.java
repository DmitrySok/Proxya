package com.mvv.proxy;

import android.content.Context;
import android.content.SharedPreferences;

import com.mvv.proxy.engine.Config;

/** Хранение настроек и сборка Config для движка. */
final class Prefs {
    private Prefs() {}

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    static Config load(Context c) {
        SharedPreferences p = sp(c);
        Config cfg = new Config();
        cfg.mode = p.getString("mode", "selected");
        cfg.bypassLocal = p.getBoolean("bypassLocal", true);
        cfg.blockOnFail = p.getBoolean("blockOnFail", true);
        for (String s : p.getString("sites", "").split("[\\s,;]+")) {
            if (!s.isEmpty()) cfg.sites.add(s);
        }
        String host = p.getString("host", "").trim();
        if (!host.isEmpty()) {
            Config.Server sv = new Config.Server();
            sv.scheme = p.getString("scheme", "socks5");
            sv.host = host;
            sv.port = p.getInt("port", 1080);
            sv.username = p.getString("user", "");
            sv.password = p.getString("pass", "");
            cfg.server = sv;
        }
        return cfg;
    }
}
