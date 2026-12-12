package com.moamen.wificards;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Builds the printable A4 card sheet (HTML) that goes to the Android print sheet or a PDF. */
public class Sheet {

    public static String build(JSONObject batch, int perPage, String ssid, String title) {
        if (batch == null) return null;
        JSONArray cards = batch.optJSONArray("cards");
        List<JSONObject> good = new ArrayList<>();
        if (cards != null) {
            for (int i = 0; i < cards.length(); i++) {
                JSONObject c = cards.optJSONObject(i);
                if (c != null && c.optBoolean("ok", true)) good.add(c);
            }
        }
        if (good.isEmpty()) return null;

        if (perPage < 2) perPage = 2;
        if (perPage > 16) perPage = 16;
        if (perPage % 2 == 1) perPage = perPage + 1;
        int rows = perPage / 2;

        double pageH = 285.0;
        double gap = 3.0;
        double cardH = (pageH - (rows - 1) * gap) / rows;
        double pt = cardH * 2.835;

        String label = batch.optString("label", "");
        String uptimeLabel = batch.optString("uptimeLabel", "");
        String profile = batch.optString("profile", "");
        if (title == null || title.trim().isEmpty()) title = "كروت الإنترنت";
        if (ssid == null) ssid = "";

        StringBuilder css = new StringBuilder();
        css.append("@page{size:A4;margin:6mm}")
                .append("*{box-sizing:border-box;-webkit-print-color-adjust:exact}")
                .append("body{margin:0;background:#fff;color:#111;font-family:'Noto Naskh Arabic','Noto Sans Arabic','Droid Arabic Naskh',sans-serif}")
                .append(".page{width:198mm;height:").append(fmt(pageH)).append("mm;display:grid;grid-template-columns:1fr 1fr;")
                .append("grid-auto-rows:").append(fmt(cardH)).append("mm;gap:").append(fmt(gap)).append("mm;")
                .append("page-break-after:always;break-after:page}")
                .append(".page:last-child{page-break-after:auto;break-after:auto}")
                .append(".c{border:0.4mm dashed #555;border-radius:2.5mm;padding:").append(fmt(cardH * 0.055))
                .append("mm;display:flex;flex-direction:column;justify-content:space-between;overflow:hidden}")
                .append(".hd{display:flex;justify-content:space-between;align-items:center;border-bottom:0.25mm solid #999;padding-bottom:")
                .append(fmt(cardH * 0.03)).append("mm}")
                .append(".ttl{font-size:").append(fmt(pt * 0.085)).append("pt;font-weight:700}")
                .append(".ssid{font-size:").append(fmt(pt * 0.075)).append("pt;font-weight:700;color:#0b6}")
                .append(".line{display:flex;justify-content:space-between;align-items:center;gap:2mm;line-height:1.15}")
                .append(".lbl{font-size:").append(fmt(pt * 0.078)).append("pt;color:#444;white-space:nowrap;font-weight:600}")
                .append(".u{font-family:monospace;font-size:").append(fmt(pt * 0.13)).append("pt;font-weight:700;direction:ltr;unicode-bidi:embed;letter-spacing:0.5pt}")
                .append(".p{font-family:monospace;font-size:").append(fmt(pt * 0.19)).append("pt;font-weight:700;direction:ltr;unicode-bidi:embed;letter-spacing:1.2pt}")
                .append(".ft{display:flex;flex-direction:column;align-items:center;gap:0.6mm;border-top:0.25mm solid #ccc;padding-top:")
                .append(fmt(cardH * 0.025)).append("mm}")
                .append(".meta{display:flex;align-items:center;gap:1.2mm;font-size:").append(fmt(pt * 0.068))
                .append("pt;color:#333;white-space:nowrap;overflow:hidden;max-width:100%}")
                .append(".meta .sep{color:#aaa}")
                .append(".hint{font-size:").append(fmt(pt * 0.058)).append("pt;color:#777;text-align:center}");

        StringBuilder body = new StringBuilder();
        for (int start = 0; start < good.size(); start += perPage) {
            body.append("<div class=\"page\">");
            for (int i = start; i < Math.min(start + perPage, good.size()); i++) {
                JSONObject c = good.get(i);
                String u = esc(c.optString("u", ""));
                String p = esc(c.optString("p", ""));
                body.append("<div class=\"c\">")
                        .append("<div class=\"hd\"><span class=\"ttl\">").append(esc(title)).append("</span>")
                        .append("<span class=\"ssid\">").append(esc(ssid)).append("</span></div>")
                        .append("<div><div class=\"line\"><span class=\"lbl\">اسم المستخدم</span><span class=\"u\">")
                        .append(u).append("</span></div>")
                        .append("<div class=\"line\"><span class=\"lbl\">كلمة المرور</span><span class=\"p\">")
                        .append(p).append("</span></div></div>")
                        .append("<div class=\"ft\"><div class=\"meta\">");
                boolean first = true;
                if (!uptimeLabel.isEmpty()) {
                    body.append("<span>المدة: ").append(esc(uptimeLabel)).append("</span>");
                    first = false;
                }
                if (!profile.isEmpty()) {
                    if (!first) body.append("<span class=\"sep\">·</span>");
                    body.append("<span><bdi>").append(esc(profile)).append("</bdi></span>");
                    first = false;
                }
                if (!label.isEmpty()) {
                    if (!first) body.append("<span class=\"sep\">·</span>");
                    body.append("<span>").append(esc(label)).append("</span>");
                }
                body.append("</div>")
                        .append("<div class=\"hint\">اتصل بالشبكة وافتح المتصفح</div></div>")
                        .append("</div>");
            }
            body.append("</div>");
        }

        return "<!doctype html><html dir=\"rtl\" lang=\"ar\"><head><meta charset=\"utf-8\">" +
                "<title>" + esc(title) + "</title><style>" + css + "</style></head><body>" + body + "</body></html>";
    }

    static String fmt(double d) {
        return String.format(java.util.Locale.US, "%.2f", d);
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
