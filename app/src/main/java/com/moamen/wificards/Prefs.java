package com.moamen.wificards;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** Router connection + print preferences. Everything stays on this device. */
public class Prefs {

    private static final String FILE = "wificards";

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String s(Context c, String k, String def) {
        return sp(c).getString(k, def);
    }

    public static int i(Context c, String k, int def) {
        return sp(c).getInt(k, def);
    }

    public static JSONObject load(Context c) {
        JSONObject o = new JSONObject();
        try {
            o.put("host", s(c, "host", ""));
            o.put("restPort", i(c, "restPort", 80));
            o.put("apiPort", i(c, "apiPort", 8728));
            o.put("scheme", s(c, "scheme", "http"));
            o.put("user", s(c, "user", "admin"));
            o.put("pass", s(c, "pass", ""));
            o.put("mode", s(c, "mode", "auto"));
            o.put("ssid", s(c, "ssid", ""));
            o.put("perPage", i(c, "perPage", 8));
            o.put("title", s(c, "title", "كروت الإنترنت"));
            o.put("connected", sp(c).getBoolean("connected", false));
        } catch (Exception ignored) {
        }
        return o;
    }

    public static void save(Context c, JSONObject o) {
        SharedPreferences.Editor e = sp(c).edit();
        if (o.has("host")) e.putString("host", o.optString("host", ""));
        if (o.has("restPort")) e.putInt("restPort", o.optInt("restPort", 80));
        if (o.has("apiPort")) e.putInt("apiPort", o.optInt("apiPort", 8728));
        if (o.has("scheme")) e.putString("scheme", o.optString("scheme", "http"));
        if (o.has("user")) e.putString("user", o.optString("user", "admin"));
        if (o.has("pass")) e.putString("pass", o.optString("pass", ""));
        if (o.has("mode")) e.putString("mode", o.optString("mode", "auto"));
        if (o.has("ssid")) e.putString("ssid", o.optString("ssid", ""));
        if (o.has("perPage")) e.putInt("perPage", o.optInt("perPage", 8));
        if (o.has("title")) e.putString("title", o.optString("title", "كروت الإنترنت"));
        if (o.has("connected")) e.putBoolean("connected", o.optBoolean("connected", false));
        e.apply();
    }
}
