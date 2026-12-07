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
        Servers.Server sv = Servers.selected(c);
        if (sv != null && !sv.host.isEmpty()) {
            Config.Server cs = new Config.Server();
            cs.scheme = sv.scheme;
            cs.host = sv.host;
            cs.port = sv.port;
            cs.username = sv.user;
            cs.password = sv.pass;
            cfg.server = cs;
        }
        return cfg;
    }
}
