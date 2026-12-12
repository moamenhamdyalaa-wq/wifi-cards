package com.moamen.wificards;

import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** The single entry point the UI calls: window.Native.call(op, jsonPayload). */
public class Bridge {

    private final MainActivity act;
    private final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final AtomicInteger seq = new AtomicInteger(0);

    public Bridge(MainActivity a) {
        act = a;
    }

    @JavascriptInterface
    public String call(final String op, final String payload) {
        final String id = "r" + seq.incrementAndGet();
        pool.execute(new Runnable() {
            @Override
            public void run() {
                String res;
                try {
                    res = handle(op, payload);
                } catch (Throwable t) {
                    String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    res = fail("حصل خطأ غير متوقع: " + m);
                }
                deliver(id, res);
            }
        });
        return id;
    }

    private void deliver(String id, String json) {
        act.js("window.nativeResult&&window.nativeResult(" + JSONObject.quote(id) + "," + JSONObject.quote(json) + ")");
    }

    private void progress(int done, int total, String name) {
        act.js("window.nativeProgress&&window.nativeProgress(" + done + "," + total + "," + JSONObject.quote(name) + ")");
    }

    static String fail(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message);
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    static String okJson(JSONObject o) {
        try {
            o.put("ok", true);
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    private String handle(String op, String payload) throws Exception {
        JSONObject p = new JSONObject(payload == null || payload.isEmpty() ? "{}" : payload);

        if ("app.exit".equals(op)) {
            act.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    act.finish();
                }
            });
            return okJson(new JSONObject());
        }

        if ("settings.load".equals(op)) {
            JSONObject o = Prefs.load(act);
            o.put("ok", true);
            return o.toString();
        }

        if ("settings.save".equals(op)) {
            Prefs.save(act, p);
            return okJson(new JSONObject());
        }

        if ("router.test".equals(op)) {
            JSONObject r = Router.test(p);
            if (r.optBoolean("ok")) {
                JSONObject save = new JSONObject(p.toString());
                save.put("connected", true);
                Prefs.save(act, save);
            }
            return r.toString();
        }

        if ("router.create".equals(op)) {
            JSONObject cfg = p.optJSONObject("cfg");
            JSONArray cards = p.optJSONArray("cards");
            if (cards == null) cards = new JSONArray();
            JSONObject r = Router.create(cfg, cards,
                    p.optString("profile", ""),
                    p.optString("uptime", ""),
                    p.optString("bytes", ""),
                    p.optString("comment", ""),
                    p.optString("charset", "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"),
                    new Router.Progress() {
                        @Override
                        public void onProgress(int done, int total, String name) {
                            progress(done, total, name);
                        }
                    });
            return r.toString();
        }

        if ("history.save".equals(op)) {
            JSONObject batch = p.optJSONObject("batch");
            if (batch == null) return fail("مفيش بيانات للدفعة");
            String id = Store.save(act, batch);
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("total", batch.optInt("total", 0));
            o.put("made", batch.optInt("made", 0));
            return okJson(o);
        }

        if ("history.list".equals(op)) {
            JSONObject o = new JSONObject();
            o.put("batches", Store.list(act));
            return okJson(o);
        }

        if ("history.get".equals(op)) {
            JSONObject b = Store.get(act, p.optString("id", ""));
            if (b == null) return fail("الدفعة مش موجودة");
            JSONObject o = new JSONObject();
            o.put("batch", b);
            return okJson(o);
        }

        if ("history.delete".equals(op)) {
            Store.delete(act, p.optString("id", ""));
            return okJson(new JSONObject());
        }

        if ("export.rsc".equals(op) || "export.csv".equals(op)) {
            JSONObject batch = Store.get(act, p.optString("id", ""));
            if (batch == null) return fail("الدفعة مش موجودة");
            File f = "export.rsc".equals(op) ? Exporter.writeRsc(act, batch) : Exporter.writeCsv(act, batch);
            Exporter.share(act, f);
            JSONObject o = new JSONObject();
            o.put("file", f.getName());
            return okJson(o);
        }

        if ("sheet.print".equals(op)) {
            final JSONObject batch = Store.get(act, p.optString("id", ""));
            if (batch == null) return fail("الدفعة مش موجودة");
            String html = Sheet.build(batch, p.optInt("perPage", 8), p.optString("ssid", ""), p.optString("title", ""));
            if (html == null) return fail("مفيش كروت صالحة للطباعة في الدفعة دي");
            Exporter.printSheet(act, html, "krooot-" + Exporter.safeName(batch.optString("label", "")));
            return okJson(new JSONObject());
        }

        if ("sheet.pdf".equals(op)) {
            final JSONObject batch = Store.get(act, p.optString("id", ""));
            if (batch == null) return fail("الدفعة مش موجودة");
            String html = Sheet.build(batch, p.optInt("perPage", 8), p.optString("ssid", ""), p.optString("title", ""));
            if (html == null) return fail("مفيش كروت صالحة للطباعة في الدفعة دي");
            final String job = "krooot-" + Exporter.safeName(batch.optString("label", ""));
            Exporter.exportPdf(act, html, job, new Exporter.Cb() {
                @Override
                public void done(File file, String error) {
                    if (file == null) {
                        deliver("pdf", fail(error == null ? "فشل إنشاء ملف PDF" : error));
                        return;
                    }
                    Exporter.share(act, file);
                    JSONObject o = new JSONObject();
                    try {
                        o.put("file", file.getName());
                        o.put("bytes", file.length());
                    } catch (Exception ignored) {
                    }
                    deliver("pdf", okJson(o));
                }
            });
            return "{\"ok\":true,\"pending\":true}";
        }

        return fail("عملية غير معروفة: " + op);
    }
}
