package com.moamen.wificards;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Printing, PDF export and file sharing. */
public class Exporter {

    public interface Cb {
        void done(File file, String error);
    }

    // -------------------------------------------------------------- printing

    private static WebView attach(Activity a) {
        FrameLayout root = a.findViewById(android.R.id.content);
        WebView wv = new WebView(a);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(794, 1123);
        lp.leftMargin = -4000;
        wv.setLayoutParams(lp);
        wv.setAlpha(0f);
        root.addView(wv);
        return wv;
    }

    private static void detach(WebView wv) {
        try {
            ViewGroup p = (ViewGroup) wv.getParent();
            if (p != null) p.removeView(wv);
            wv.destroy();
        } catch (Throwable ignored) {
        }
    }

    public static void printSheet(final Activity a, final String html, final String job) {
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                final WebView wv = attach(a);
                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView v, String url) {
                        try {
                            PrintManager pm = (PrintManager) a.getSystemService(Context.PRINT_SERVICE);
                            PrintAttributes attrs = new PrintAttributes.Builder()
                                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                    .build();
                            pm.print(job, wv.createPrintDocumentAdapter(job), attrs);
                        } catch (Throwable t) {
                            // nothing else to do: the print sheet could not open
                        }
                    }
                });
                wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
            }
        });
    }

    public static void exportPdf(final Activity a, final String html, final String job, final Cb cb) {
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                final WebView wv = attach(a);
                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public void onPageFinished(WebView v, String url) {
                        try {
                            final PrintDocumentAdapter adapter = wv.createPrintDocumentAdapter(job);
                            PrintAttributes attrs = new PrintAttributes.Builder()
                                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                                    .setResolution(new PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                    .build();
                            final File out = new File(ShareProvider.dir(a), job + ".pdf");
                            adapter.onStart();
                            adapter.onLayout(null, attrs, new android.os.CancellationSignal(), new PrintDocumentAdapter.LayoutResultCallback() {
                                @Override
                                public void onLayoutFinished(PrintDocumentInfo info, boolean changed) {
                                    try {
                                        final ParcelFileDescriptor pfd = ParcelFileDescriptor.open(out,
                                                ParcelFileDescriptor.MODE_CREATE
                                                        | ParcelFileDescriptor.MODE_READ_WRITE
                                                        | ParcelFileDescriptor.MODE_TRUNCATE);
                                        adapter.onWrite(new PageRange[]{PageRange.ALL_PAGES}, pfd,
                                                new android.os.CancellationSignal(),
                                                new PrintDocumentAdapter.WriteResultCallback() {
                                                    @Override
                                                    public void onWriteFinished(PageRange[] pages) {
                                                        try {
                                                            pfd.close();
                                                        } catch (Exception ignored) {
                                                        }
                                                        detach(wv);
                                                        cb.done(out.exists() && out.length() > 0 ? out : null,
                                                                out.exists() && out.length() > 0 ? null : "ملف PDF طلع فاضي");
                                                    }

                                                    @Override
                                                    public void onWriteFailed(CharSequence error) {
                                                        try {
                                                            pfd.close();
                                                        } catch (Exception ignored) {
                                                        }
                                                        detach(wv);
                                                        cb.done(null, "فشل إنشاء ملف PDF");
                                                    }
                                                });
                                    } catch (Throwable t) {
                                        detach(wv);
                                        cb.done(null, "فشل إنشاء ملف PDF");
                                    }
                                }

                                @Override
                                public void onLayoutFailed(CharSequence error) {
                                    detach(wv);
                                    cb.done(null, "فشل تحضير صفحات PDF");
                                }
                            }, null);
                        } catch (Throwable t) {
                            detach(wv);
                            cb.done(null, "فشل إنشاء ملف PDF");
                        }
                    }
                });
                wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
            }
        });
    }

    // --------------------------------------------------------------- exports

    public static File writeRsc(Activity a, JSONObject batch) throws Exception {
        JSONArray cards = batch.optJSONArray("cards");
        String label = batch.optString("label", "");
        String profile = batch.optString("profile", "default");
        String uptime = batch.optString("uptime", "");
        String comment = batch.optString("comment", "");
        StringBuilder sb = new StringBuilder();
        sb.append("# كروت الواي فاي — ").append(label).append(" — ").append(stamp()).append("\n");
        sb.append("/ip hotspot user\n");
        if (cards != null) {
            for (int i = 0; i < cards.length(); i++) {
                JSONObject c = cards.optJSONObject(i);
                if (c == null || !c.optBoolean("ok", true)) continue;
                sb.append("add name=").append(c.optString("u", ""))
                        .append(" password=").append(c.optString("p", ""))
                        .append(" profile=").append(profile.isEmpty() ? "default" : profile);
                if (!uptime.isEmpty()) sb.append(" limit-uptime=").append(uptime);
                String cm = comment.isEmpty() ? label : comment + " " + label;
                if (!cm.trim().isEmpty()) {
                    sb.append(" comment=\"").append(cm.replace("\"", "'").trim()).append("\"");
                }
                sb.append("\n");
            }
        }
        return write(a, "krooot-" + safeName(label) + ".rsc", sb.toString(), false);
    }

    public static File writeCsv(Activity a, JSONObject batch) throws Exception {
        JSONArray cards = batch.optJSONArray("cards");
        String profile = batch.optString("profile", "default");
        String uptime = batch.optString("uptimeLabel", batch.optString("uptime", ""));
        StringBuilder sb = new StringBuilder();
        sb.append("name,password,profile,duration\n");
        if (cards != null) {
            for (int i = 0; i < cards.length(); i++) {
                JSONObject c = cards.optJSONObject(i);
                if (c == null || !c.optBoolean("ok", true)) continue;
                sb.append(c.optString("u", "")).append(",")
                        .append(c.optString("p", "")).append(",")
                        .append(csv(profile)).append(",")
                        .append(csv(uptime)).append("\n");
            }
        }
        return write(a, "krooot-" + safeName(batch.optString("label", "")) + ".csv", sb.toString(), true);
    }

    private static File write(Activity a, String name, String content, boolean bom) throws Exception {
        File f = new File(ShareProvider.dir(a), name);
        FileOutputStream fos = new FileOutputStream(f);
        if (bom) fos.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        OutputStreamWriter w = new OutputStreamWriter(fos, "UTF-8");
        w.write(content);
        w.flush();
        w.close();
        return f;
    }

    public static void share(final Activity a, final File f) {
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                try {
                    Uri uri = ShareProvider.uriFor(a, f);
                    String type = a.getContentResolver().getType(uri);
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(type == null ? "application/octet-stream" : type);
                    i.putExtra(Intent.EXTRA_STREAM, uri);
                    i.putExtra(Intent.EXTRA_SUBJECT, f.getName());
                    i.setClipData(ClipData.newUri(a.getContentResolver(), f.getName(), uri));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    a.startActivity(Intent.createChooser(i, "مشاركة الملف"));
                } catch (Throwable ignored) {
                }
            }
        });
    }

    static String stamp() {
        return new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(new Date());
    }

    static String safeName(String s) {
        if (s == null || s.trim().isEmpty()) return "batch";
        String t = s.trim().replaceAll("[^\\p{L}\\p{N}_-]+", "-");
        if (t.length() > 30) t = t.substring(0, 30);
        return t;
    }

    static String csv(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"")) return "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }
}
