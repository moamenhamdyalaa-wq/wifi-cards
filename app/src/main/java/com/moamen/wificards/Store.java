package com.moamen.wificards;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONObject;

/** Local batch history. Nothing leaves the device. */
public class Store extends SQLiteOpenHelper {

    private static final String NAME = "batches.db";
    private static final int VERSION = 1;

    public Store(Context c) {
        super(c.getApplicationContext(), NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE batches (id TEXT PRIMARY KEY, created_at INTEGER, label TEXT, " +
                "profile TEXT, uptime TEXT, ssid TEXT, total INTEGER, made INTEGER, json TEXT)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS batches");
        onCreate(db);
    }

    public static String save(Context c, JSONObject batch) {
        Store s = new Store(c);
        try {
            String id = batch.optString("id", "");
            if (id.isEmpty()) {
                id = "b" + System.currentTimeMillis();
                batch.put("id", id);
            }
            JSONArray cards = batch.optJSONArray("cards");
            int total = cards == null ? 0 : cards.length();
            int made = 0;
            if (cards != null) {
                for (int i = 0; i < cards.length(); i++) {
                    JSONObject card = cards.optJSONObject(i);
                    if (card != null && card.optBoolean("ok", false)) made++;
                }
            }
            batch.put("total", total);
            batch.put("made", made);
            ContentValues v = new ContentValues();
            v.put("id", id);
            v.put("created_at", batch.optLong("createdAt", System.currentTimeMillis()));
            v.put("label", batch.optString("label", ""));
            v.put("profile", batch.optString("profile", ""));
            v.put("uptime", batch.optString("uptimeLabel", batch.optString("uptime", "")));
            v.put("ssid", batch.optString("ssid", ""));
            v.put("total", total);
            v.put("made", made);
            v.put("json", batch.toString());
            s.getWritableDatabase().insertWithOnConflict("batches", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            return id;
        } catch (Exception e) {
            return "";
        } finally {
            s.close();
        }
    }

    public static JSONArray list(Context c) {
        JSONArray out = new JSONArray();
        Store s = new Store(c);
        Cursor cur = null;
        try {
            cur = s.getReadableDatabase().query("batches", new String[]{"id", "created_at", "label",
                            "profile", "uptime", "ssid", "total", "made"},
                    null, null, null, null, "created_at DESC");
            while (cur.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", cur.getString(0));
                o.put("createdAt", cur.getLong(1));
                o.put("label", cur.getString(2) == null ? "" : cur.getString(2));
                o.put("profile", cur.getString(3) == null ? "" : cur.getString(3));
                o.put("uptimeLabel", cur.getString(4) == null ? "" : cur.getString(4));
                o.put("ssid", cur.getString(5) == null ? "" : cur.getString(5));
                o.put("total", cur.getInt(6));
                o.put("made", cur.getInt(7));
                out.put(o);
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
            s.close();
        }
        return out;
    }

    public static JSONObject get(Context c, String id) {
        Store s = new Store(c);
        Cursor cur = null;
        try {
            cur = s.getReadableDatabase().query("batches", new String[]{"json"}, "id=?",
                    new String[]{id}, null, null, null);
            if (cur.moveToNext()) return new JSONObject(cur.getString(0));
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
            s.close();
        }
        return null;
    }

    public static void delete(Context c, String id) {
        Store s = new Store(c);
        try {
            s.getWritableDatabase().delete("batches", "id=?", new String[]{id});
        } catch (Exception ignored) {
        } finally {
            s.close();
        }
    }
}
