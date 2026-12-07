package com.mvv.proxy;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Список сохранённых серверов и выбранный сервер. */
final class Servers {
    private Servers() {}

    static final class Server {
        String id = UUID.randomUUID().toString();
        String scheme = "socks5";
        String host = "";
        int port = 1080;
        String user = "";
        String pass = "";
        String country = "";   // двухбуквенный код страны, например DE
    }

    private static final String KEY = "servers", SEL = "selected";

    private static SharedPreferences sp(Context c) { return Prefs.sp(c); }

    private static JSONObject toJson(Server s) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", s.id);
        o.put("scheme", s.scheme);
        o.put("host", s.host);
        o.put("port", s.port);
        o.put("user", s.user);
        o.put("pass", s.pass);
        o.put("country", s.country);
        return o;
    }

    static synchronized List<Server> list(Context c) {
        SharedPreferences p = sp(c);
        List<Server> out = new ArrayList<>();
        if (!p.contains(KEY)) {
            // перенос единственного прокси из прошлой версии приложения
            String host = p.getString("host", "").trim();
            if (!host.isEmpty()) {
                Server s = new Server();
                s.scheme = p.getString("scheme", "socks5");
                s.host = host;
                s.port = p.getInt("port", 1080);
                s.user = p.getString("user", "");
                s.pass = p.getString("pass", "");
                out.add(s);
                save(c, out);
                p.edit().putString(SEL, s.id).apply();
            }
            return out;
        }
        try {
            JSONArray a = new JSONArray(p.getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Server s = new Server();
                s.id = o.optString("id", s.id);
                s.scheme = o.optString("scheme", "socks5");
                s.host = o.optString("host", "");
                s.port = o.optInt("port", 1080);
                s.user = o.optString("user", "");
                s.pass = o.optString("pass", "");
                s.country = o.optString("country", "");
                out.add(s);
            }
        } catch (JSONException ignored) { /* пустой список */ }
        return out;
    }

    static synchronized void save(Context c, List<Server> l) {
        JSONArray a = new JSONArray();
        try {
            for (Server s : l) a.put(toJson(s));
        } catch (JSONException ignored) { /* не должно случиться */ }
        sp(c).edit().putString(KEY, a.toString()).apply();
    }

    static synchronized Server selected(Context c) {
        List<Server> l = list(c);
        String id = sp(c).getString(SEL, "");
        for (Server s : l) if (s.id.equals(id)) return s;
        return l.isEmpty() ? null : l.get(0);
    }

    static synchronized void select(Context c, String id) {
        sp(c).edit().putString(SEL, id).apply();
    }

    static synchronized void upsert(Context c, Server s, boolean makeSelected) {
        List<Server> l = list(c);
        boolean found = false;
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).id.equals(s.id)) { l.set(i, s); found = true; break; }
        }
        if (!found) l.add(s);
        save(c, l);
        if (makeSelected || !found) select(c, s.id);
    }

    static synchronized void delete(Context c, String id) {
        List<Server> l = list(c);
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i).id.equals(id)) { l.remove(i); break; }
        }
        save(c, l);
        if (id.equals(sp(c).getString(SEL, ""))) select(c, l.isEmpty() ? "" : l.get(0).id);
    }

    static synchronized void setCountry(Context c, String id, String code) {
        List<Server> l = list(c);
        for (Server s : l) if (s.id.equals(id)) s.country = code;
        save(c, l);
    }
}
