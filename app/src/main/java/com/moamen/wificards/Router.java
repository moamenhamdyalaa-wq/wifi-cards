package com.moamen.wificards;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Talks to a MikroTik RouterOS device.
 *
 * Two routes are supported:
 *  - REST API (RouterOS v7, http/https on the www or www-ssl port)  -> preferred
 *  - Classic API (port 8728, RouterOS v6 and v7)                   -> fallback
 *
 * Nothing is ever reported as created unless the router confirmed the user exists.
 */
public class Router {

    public interface Progress {
        void onProgress(int done, int total, String name);
    }

    public static class Cfg {
        String host = "";
        String user = "admin";
        String pass = "";
        String mode = "auto";     // auto | rest | api
        String scheme = "http";   // http | https
        int restPort = 80;
        int apiPort = 8728;

        static Cfg from(JSONObject o) {
            Cfg c = new Cfg();
            if (o == null) return c;
            c.host = o.optString("host", "").trim();
            c.user = o.optString("user", "admin");
            c.pass = o.optString("pass", "");
            c.mode = o.optString("mode", "auto");
            c.scheme = o.optString("scheme", "http");
            c.restPort = o.optInt("restPort", 80);
            c.apiPort = o.optInt("apiPort", 8728);
            return c;
        }
    }

    // ---------------------------------------------------------------- errors

    static JSONObject err(String message, String hint) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message);
            if (hint != null && !hint.isEmpty()) o.put("hint", hint);
        } catch (Exception ignored) {
        }
        return o;
    }

    static JSONObject ok() {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
        } catch (Exception ignored) {
        }
        return o;
    }

    static JSONObject netError(Throwable t, Cfg c) {
        String where = c.host + ":" + c.restPort;
        if (t instanceof UnknownHostException) {
            return err("مش لاقي العنوان \"" + c.host + "\". اكتب IP الراوتر صح، مثال 192.168.88.1",
                    "لو الراوتر شغال، اتأكد إن الموبايل متوصل بنفس شبكة الواي فاي.");
        }
        if (t instanceof SocketTimeoutException) {
            return err("الراوتر ماردّش في الوقت المحدد (" + where + ").",
                    "اتأكد إن الموبايل على نفس شبكة الراوتر، وإن خدمة www (أو www-ssl) مفعّلة.");
        }
        if (t instanceof ConnectException) {
            return err("مش قادر أوصل للراوتر على " + where + ".",
                    "اتأكد من الـ IP، وإن الموبايل على نفس الشبكة. لو الراوتر v6 أو REST مقفول، جرّب «API كلاسيكي» على بورت 8728.");
        }
        if (t instanceof SSLException) {
            return err("فشل الاتصال المشفّر (https) بالراوتر.",
                    "شهادة الراوتر غالبًا مش معتمدة. جرّب http على بورت 80، أو شغّل www-ssl.");
        }
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        return err("تعذر الاتصال بالراوتر: " + m, "اتأكد من بيانات الاتصال وإن الموبايل على نفس الشبكة.");
    }

    // ------------------------------------------------------------------ REST

    static SSLSocketFactory TRUST_ALL;

    static synchronized SSLSocketFactory trustAll() {
        if (TRUST_ALL == null) {
            try {
                TrustManager[] tm = new TrustManager[]{new X509TrustManager() {
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {
                    }

                    public void checkServerTrusted(X509Certificate[] chain, String authType) {
                    }

                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                }};
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, tm, new SecureRandom());
                TRUST_ALL = ctx.getSocketFactory();
            } catch (Exception e) {
                TRUST_ALL = null;
            }
        }
        return TRUST_ALL;
    }

    static class Resp {
        int code;
        String body;
    }

    static class HttpError extends Exception {
        final int code;
        final String body;

        HttpError(int code, String body) {
            super("HTTP " + code);
            this.code = code;
            this.body = body;
        }
    }

    static class Rest {
        final Cfg c;
        final String base;

        Rest(Cfg c) {
            this.c = c;
            this.base = c.scheme + "://" + c.host + ":" + c.restPort + "/rest";
        }

        private HttpURLConnection open(String path, String method) throws Exception {
            URL u = new URL(base + path);
            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            if (conn instanceof HttpsURLConnection) {
                SSLSocketFactory f = trustAll();
                if (f != null) ((HttpsURLConnection) conn).setSSLSocketFactory(f);
                ((HttpsURLConnection) conn).setHostnameVerifier((h, s) -> true);
            }
            conn.setRequestMethod(method);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("Authorization", "Basic " + basic(c.user, c.pass));
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "WiFiCards/1.0");
            return conn;
        }

        JSONObject getJson(String path) throws Exception {
            HttpURLConnection conn = open(path, "GET");
            int code = conn.getResponseCode();
            String body = readBody(conn, code);
            if (code >= 400) throw new HttpError(code, body);
            if (body.trim().isEmpty()) return new JSONObject();
            return new JSONObject(body);
        }

        JSONArray getArray(String path) throws Exception {
            HttpURLConnection conn = open(path, "GET");
            int code = conn.getResponseCode();
            String body = readBody(conn, code);
            if (code >= 400) throw new HttpError(code, body);
            if (body.trim().isEmpty()) return new JSONArray();
            return new JSONArray(body);
        }

        JSONArray post(String path, JSONObject body) throws Exception {
            HttpURLConnection conn = open(path, "POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            byte[] bytes = body.toString().getBytes("UTF-8");
            conn.setFixedLengthStreamingMode(bytes.length);
            OutputStream os = conn.getOutputStream();
            os.write(bytes);
            os.flush();
            os.close();
            int code = conn.getResponseCode();
            String resp = readBody(conn, code);
            if (code >= 400) throw new HttpError(code, resp);
            if (resp.trim().isEmpty()) return new JSONArray();
            return new JSONArray(resp);
        }
    }

    static String basic(String user, String pass) throws Exception {
        String s = user + ":" + pass;
        return android.util.Base64.encodeToString(s.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
    }

    static String readBody(HttpURLConnection conn, int code) throws IOException {
        InputStream is = null;
        try {
            is = code < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            if (is != null) try {
                is.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Turn a REST HTTP error into a readable Arabic message. */
    static JSONObject restError(HttpError e, Cfg c) {
        String detail = "";
        try {
            if (e.body != null && !e.body.trim().isEmpty()) {
                try {
                    JSONObject j = new JSONObject(e.body);
                    detail = j.optString("detail", "");
                    if (detail.isEmpty()) detail = j.optString("message", "");
                } catch (Exception notJson) {
                    detail = e.body.trim();
                }
            }
        } catch (Exception ignored) {
        }
        switch (e.code) {
            case 401:
                return err("اسم المستخدم أو كلمة المرور غلط.",
                        "اكتب نفس بيانات الدخول اللي بتفتح بيها Winbox.");
            case 403:
                return err("المستخدم مش عنده صلاحية REST API.",
                        "من Winbox: System ← Users ← المستخدم ← Policies، علّم على rest-api واحفظ.");
            case 404:
                return err("الراوتر رد لكن مفيش REST API على البورت " + c.restPort + ".",
                        "غالبًا الراوتر RouterOS v6. جرّب «API كلاسيكي» على بورت 8728.");
            case 405:
            case 501:
                return err("الراوتر مش بيدعم REST API (RouterOS v6).",
                        "اختار «API كلاسيكي» على بورت 8728.");
            default:
                return err("الراوتر رفض الطلب (كود " + e.code + ")" + (detail.isEmpty() ? "." : ": " + detail),
                        "لو المشكلة مستمرة، اتأكد من إصدار RouterOS ومن صلاحيات المستخدم.");
        }
    }

    // --------------------------------------------------------- classic API

    static class Api {
        Socket socket;
        DataInputStream in;
        DataOutputStream out;

        void connect(String host, int port, int timeoutMs) throws IOException {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(20000);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        }

        void close() {
            try {
                if (socket != null) socket.close();
            } catch (Exception ignored) {
            }
        }

        private void writeLen(int len) throws IOException {
            if (len < 0x80) {
                out.write(len);
            } else if (len < 0x4000) {
                out.write(0x80 | (len >> 8));
                out.write(len & 0xFF);
            } else if (len < 0x200000) {
                out.write(0xC0 | (len >> 16));
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
            } else if (len < 0x10000000) {
                out.write(0xE0 | (len >> 24));
                out.write((len >> 16) & 0xFF);
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
            } else {
                out.write(0xF0);
                out.write((len >> 24) & 0xFF);
                out.write((len >> 16) & 0xFF);
                out.write((len >> 8) & 0xFF);
                out.write(len & 0xFF);
            }
        }

        private int readLen() throws IOException {
            int c = in.read();
            if (c < 0) throw new IOException("الاتصال قفل فجأة");
            if ((c & 0x80) == 0) return c;
            if ((c & 0xC0) == 0x80) return ((c & ~0xC0) << 8) + in.read();
            if ((c & 0xE0) == 0xC0) return ((c & ~0xE0) << 16) + (in.read() << 8) + in.read();
            if ((c & 0xF0) == 0xE0) return ((c & ~0xF0) << 24) + (in.read() << 16) + (in.read() << 8) + in.read();
            if ((c & 0xF8) == 0xF0) {
                int r = 0;
                for (int i = 0; i < 4; i++) r = (r << 8) + in.read();
                return r;
            }
            throw new IOException("رد غير مفهوم من الراوتر");
        }

        private void writeWord(String w) throws IOException {
            byte[] b = w.getBytes("UTF-8");
            writeLen(b.length);
            out.write(b);
        }

        void send(String... words) throws IOException {
            for (String w : words) writeWord(w);
            writeLen(0);
            out.flush();
        }

        List<String> readSentence() throws IOException {
            List<String> words = new ArrayList<>();
            while (true) {
                int len = readLen();
                if (len == 0) break;
                byte[] b = new byte[len];
                in.readFully(b);
                words.add(new String(b, "UTF-8"));
            }
            return words;
        }

        /** Reads until !done or !trap, returning every sentence seen. */
        List<List<String>> readUntilDone() throws IOException {
            List<List<String>> all = new ArrayList<>();
            while (true) {
                List<String> s = readSentence();
                if (s.isEmpty()) continue;
                all.add(s);
                String first = s.get(0);
                if ("!done".equals(first) || "!trap".equals(first) || "!fatal".equals(first)) return all;
            }
        }

        static String val(List<String> sentence, String key) {
            for (String w : sentence) {
                if (w.startsWith("=" + key + "=")) return w.substring(key.length() + 2);
            }
            return null;
        }

        static String trapMessage(List<List<String>> res) {
            for (List<String> s : res) {
                if (!s.isEmpty() && "!trap".equals(s.get(0))) {
                    String m = val(s, "message");
                    if (m != null) return m;
                }
            }
            return null;
        }

        static boolean failed(List<List<String>> res) {
            for (List<String> s : res) {
                if (!s.isEmpty() && ("!trap".equals(s.get(0)) || "!fatal".equals(s.get(0)))) return true;
            }
            return false;
        }

        void login(String user, String pass) throws Exception {
            send("/login", "=name=" + user);
            List<List<String>> res = readUntilDone();
            String trap = trapMessage(res);
            if (trap != null) throw new Exception(trap);
            String ret = null;
            for (List<String> s : res) {
                String r = val(s, "ret");
                if (r != null) ret = r;
            }
            if (ret != null) {
                // RouterOS 6.43+ : response = 0x00 || md5(password || challenge)
                byte[] challenge = hexToBytes(ret);
                MessageDigest md = MessageDigest.getInstance("MD5");
                md.update(new byte[]{0});
                md.update(pass.getBytes("UTF-8"));
                md.update(challenge);
                String hex = bytesToHex(md.digest());
                send("/login", "=name=" + user, "=response=00" + hex);
                res = readUntilDone();
                trap = trapMessage(res);
                if (trap != null) throw new Exception(trap);
            } else {
                // RouterOS older than 6.43 : plain password
                send("/login", "=name=" + user, "=password=" + pass);
                res = readUntilDone();
                trap = trapMessage(res);
                if (trap != null) throw new Exception(trap);
            }
        }

        boolean userExists(String name) throws Exception {
            send("/ip/hotspot/user/print", "?name=" + name, ".proplist=name");
            List<List<String>> res = readUntilDone();
            for (List<String> s : res) {
                if (!s.isEmpty() && "!re".equals(s.get(0))) return true;
            }
            return false;
        }
    }

    static byte[] hexToBytes(String hex) {
        int n = hex.length() / 2;
        byte[] out = new byte[n];
        for (int i = 0; i < n; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    static String bytesToHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    // ------------------------------------------------------------------ test

    public static JSONObject test(JSONObject cfgJson) {
        Cfg c = Cfg.from(cfgJson);
        if (c.host.isEmpty()) return err("اكتب IP الراوتر الأول.", "مثال: 192.168.88.1");
        if ("api".equals(c.mode)) return testApi(c);
        if ("rest".equals(c.mode)) return testRest(c);

        // auto: REST first, then the classic API
        JSONObject r = testRest(c);
        if (r.optBoolean("ok")) return r;
        String e = r.optString("error", "");
        if (e.contains("اسم المستخدم") || e.contains("صلاحية")) return r;
        JSONObject a = testApi(c);
        if (a.optBoolean("ok")) return a;
        // neither worked: report the REST error, it is the more likely one to act on
        return r;
    }

    static JSONObject testRest(Cfg c) {
        try {
            Rest rest = new Rest(c);
            JSONObject res = rest.getJson("/system/resource");
            JSONObject out = ok();
            out.put("method", "rest");
            out.put("version", res.optString("version", "?"));
            out.put("board", res.optString("board-name", ""));
            JSONArray profiles = new JSONArray();
            try {
                JSONArray arr = rest.getArray("/ip/hotspot/user/profile");
                for (int i = 0; i < arr.length(); i++) {
                    profiles.put(arr.getJSONObject(i).optString("name", ""));
                }
            } catch (Exception ignored) {
            }
            out.put("profiles", profiles);
            boolean hotspot = false;
            try {
                hotspot = rest.getArray("/ip/hotspot").length() > 0;
            } catch (Exception ignored) {
            }
            out.put("hotspot", hotspot);
            return out;
        } catch (HttpError e) {
            return restError(e, c);
        } catch (Throwable t) {
            return netError(t, c);
        }
    }

    static JSONObject testApi(Cfg c) {
        Api api = new Api();
        try {
            api.connect(c.host, c.apiPort, 8000);
            api.login(c.user, c.pass);
            JSONObject out = ok();
            out.put("method", "api");
            String version = "?";
            String board = "";
            api.send("/system/resource/print", ".proplist=version,board-name");
            for (List<String> s : api.readUntilDone()) {
                if (!s.isEmpty() && "!re".equals(s.get(0))) {
                    String v = Api.val(s, "version");
                    if (v != null) version = v;
                    String b = Api.val(s, "board-name");
                    if (b != null) board = b;
                }
            }
            out.put("version", version);
            out.put("board", board);
            JSONArray profiles = new JSONArray();
            api.send("/ip/hotspot/user/profile/print", ".proplist=name");
            for (List<String> s : api.readUntilDone()) {
                if (!s.isEmpty() && "!re".equals(s.get(0))) {
                    String n = Api.val(s, "name");
                    if (n != null) profiles.put(n);
                }
            }
            out.put("profiles", profiles);
            boolean hotspot = false;
            api.send("/ip/hotspot/print", ".proplist=name");
            for (List<String> s : api.readUntilDone()) {
                if (!s.isEmpty() && "!re".equals(s.get(0))) hotspot = true;
            }
            out.put("hotspot", hotspot);
            return out;
        } catch (ConnectException e) {
            return err("مفيش رد من API الكلاسيكي على " + c.host + ":" + c.apiPort + ".",
                    "اتأكد إن خدمة api مفعّلة في الراوتر (IP ← Services ← api)، وإن البورت صح.");
        } catch (SocketTimeoutException e) {
            return err("الراوتر ماردّش على API الكلاسيكي في الوقت المحدد.",
                    "اتأكد إن الموبايل على نفس الشبكة وإن خدمة api مفعّلة.");
        } catch (Exception e) {
            String m = e.getMessage() == null ? "خطأ غير معروف" : e.getMessage();
            if (m.toLowerCase().contains("password") || m.contains("كلمة")) {
                return err("اسم المستخدم أو كلمة المرور غلط.", "نفس بيانات Winbox.");
            }
            return err("تعذر الاتصال بالـ API الكلاسيكي: " + m,
                    "لو الراوتر v7 جرّب REST API، ولو v6 اتأكد من بورت 8728 وخدمة api.");
        } finally {
            api.close();
        }
    }

    // ---------------------------------------------------------------- create

    public static JSONObject create(JSONObject cfgJson, JSONArray cards, String profile,
                                    String uptime, String bytes, String comment,
                                    String charset, Progress progress) {
        Cfg c = Cfg.from(cfgJson);
        JSONObject out = new JSONObject();
        JSONArray results = new JSONArray();
        try {
            if ("api".equals(c.mode)) return createApi(c, cards, profile, uptime, bytes, comment, charset, progress);
            // auto / rest
            JSONObject r = createRest(c, cards, profile, uptime, bytes, comment, charset, progress);
            if (r.optBoolean("transportFailed", false) && "auto".equals(c.mode)) {
                r = createApi(c, cards, profile, uptime, bytes, comment, charset, progress);
            }
            return r;
        } catch (Throwable t) {
            JSONObject e = netError(t, c);
            try {
                e.put("results", results);
            } catch (Exception ignored) {
            }
            return e;
        }
    }

    static JSONObject createRest(Cfg c, JSONArray cards, String profile, String uptime, String bytes,
                                 String comment, String charset, Progress progress) {
        Rest rest = new Rest(c);
        JSONArray results = new JSONArray();
        int connErrors = 0;
        String fatal = null;
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            String name = card == null ? "" : card.optString("u", "");
            String pass = card == null ? "" : card.optString("p", "");
            JSONObject r = new JSONObject();
            try {
                r.put("u", name);
                if (fatal != null) {
                    r.put("ok", false);
                    r.put("error", fatal);
                    results.put(r);
                    continue;
                }
                JSONObject body = new JSONObject();
                body.put("name", name);
                body.put("password", pass);
                if (profile != null && !profile.isEmpty()) body.put("profile", profile);
                if (uptime != null && !uptime.isEmpty()) body.put("limit-uptime", uptime);
                if (bytes != null && !bytes.isEmpty()) body.put("limit-bytes-total", bytes);
                if (comment != null && !comment.isEmpty()) body.put("comment", comment);
                try {
                    JSONArray created = rest.post("/ip/hotspot/user", body);
                    r.put("ok", true);
                    r.put("id", created.length() > 0 ? created.optJSONObject(0).optString(".id", "") : "");
                } catch (HttpError he) {
                    String detail = he.body == null ? "" : he.body;
                    if (isDuplicate(detail) && charset != null && !charset.isEmpty()) {
                        String fresh = randomName(name.length(), charset);
                        body.put("name", fresh);
                        try {
                            rest.post("/ip/hotspot/user", body);
                            r.put("ok", true);
                            r.put("u", fresh);
                            r.put("renamed", true);
                            name = fresh;
                        } catch (HttpError he2) {
                            r.put("ok", false);
                            r.put("error", shortError(he2));
                        }
                    } else {
                        r.put("ok", false);
                        r.put("error", shortError(he));
                    }
                    if (he.code == 401 || he.code == 403) {
                        fatal = he.code == 401 ? "الراوتر رفض بيانات الدخول" : "المستخدم مش عنده صلاحية rest-api";
                        r.put("error", fatal);
                    }
                }
                // confirm on the router before calling it created
                if (r.optBoolean("ok", false)) {
                    try {
                        String q = "/ip/hotspot/user?name=" + URLEncoder.encode(name, "UTF-8");
                        boolean there = rest.getArray(q).length() > 0;
                        if (!there) {
                            r.put("ok", false);
                            r.put("error", "الراوتر مقالش إن الكارت اتسجل");
                        }
                    } catch (HttpError he) {
                        r.put("ok", false);
                        r.put("error", "اتأكدنا من الكارت على الراوتر وفشل: " + shortError(he));
                    }
                }
                results.put(r);
                connErrors = 0;
            } catch (ConnectException | SocketTimeoutException | SSLException | UnknownHostException e) {
                connErrors++;
                try {
                    r.put("ok", false);
                    r.put("error", "انقطع الاتصال بالراوتر");
                } catch (Exception ignored) {
                }
                results.put(r);
                if (connErrors >= 2) fatal = "انقطع الاتصال بالراوتر قبل باقي الكروت";
            } catch (Exception e) {
                try {
                    r.put("ok", false);
                    r.put("error", e.getMessage() == null ? "خطأ غير معروف" : e.getMessage());
                } catch (Exception ignored) {
                }
                results.put(r);
            }
            if (progress != null) progress.onProgress(i + 1, cards.length(), name);
        }
        JSONObject out = ok();
        try {
            out.put("results", results);
            out.put("method", "rest");
        } catch (Exception ignored) {
        }
        return out;
    }

    static JSONObject createApi(Cfg c, JSONArray cards, String profile, String uptime, String bytes,
                                String comment, String charset, Progress progress) {
        Api api = new Api();
        JSONArray results = new JSONArray();
        try {
            api.connect(c.host, c.apiPort, 8000);
            api.login(c.user, c.pass);
        } catch (Exception e) {
            JSONObject errOut = err("تعذر الاتصال بالـ API الكلاسيكي: " + (e.getMessage() == null ? "خطأ" : e.getMessage()),
                    "اتأكد إن خدمة api مفعّلة على بورت " + c.apiPort + "، وإن الراوتر والموبايل على نفس الشبكة.");
            try {
                errOut.put("results", results);
                errOut.put("transportFailed", true);
            } catch (Exception ignored) {
            }
            api.close();
            return errOut;
        }
        String fatal = null;
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            String name = card == null ? "" : card.optString("u", "");
            String pass = card == null ? "" : card.optString("p", "");
            JSONObject r = new JSONObject();
            try {
                r.put("u", name);
                if (fatal != null) {
                    r.put("ok", false);
                    r.put("error", fatal);
                    results.put(r);
                    continue;
                }
                boolean made = false;
                String trap = null;
                for (int attempt = 0; attempt < 2 && !made; attempt++) {
                    List<String> words = new ArrayList<>();
                    words.add("/ip/hotspot/user/add");
                    words.add("=name=" + name);
                    words.add("=password=" + pass);
                    if (profile != null && !profile.isEmpty()) words.add("=profile=" + profile);
                    if (uptime != null && !uptime.isEmpty()) words.add("=limit-uptime=" + uptime);
                    if (bytes != null && !bytes.isEmpty()) words.add("=limit-bytes-total=" + bytes);
                    if (comment != null && !comment.isEmpty()) words.add("=comment=" + comment);
                    api.send(words.toArray(new String[0]));
                    List<List<String>> res = api.readUntilDone();
                    trap = Api.trapMessage(res);
                    if (trap == null) {
                        made = true;
                    } else if (isDuplicate(trap) && charset != null && !charset.isEmpty() && attempt == 0) {
                        name = randomName(name.length(), charset);
                        trap = null;
                        r.put("u", name);
                        r.put("renamed", true);
                    }
                }
                if (made) {
                    boolean there = api.userExists(name);
                    r.put("ok", there);
                    if (!there) r.put("error", "الراوتر مقالش إن الكارت اتسجل");
                } else {
                    r.put("ok", false);
                    r.put("error", trap == null ? "الراوتر رفض الكارت" : trap);
                }
                results.put(r);
            } catch (Exception e) {
                try {
                    r.put("ok", false);
                    r.put("error", "انقطع الاتصال بالراوتر");
                } catch (Exception ignored) {
                }
                results.put(r);
                fatal = "انقطع الاتصال بالراوتر قبل باقي الكروت";
            }
            if (progress != null) progress.onProgress(i + 1, cards.length(), name);
        }
        api.close();
        JSONObject out = ok();
        try {
            out.put("results", results);
            out.put("method", "api");
        } catch (Exception ignored) {
        }
        return out;
    }

    static boolean isDuplicate(String s) {
        if (s == null) return false;
        String t = s.toLowerCase();
        return t.contains("already have user with this name") || t.contains("already exists")
                || t.contains("same name") || t.contains("duplicate");
    }

    static String shortError(HttpError e) {
        try {
            JSONObject j = new JSONObject(e.body == null ? "{}" : e.body);
            String d = j.optString("detail", "");
            if (!d.isEmpty()) {
                if (d.contains("already have user with this name")) return "الاسم موجود على الراوتر بالفعل";
                return d;
            }
        } catch (Exception ignored) {
        }
        if (e.code == 400) return "الراوتر رفض الكارت (بيانات غير مقبولة)";
        if (e.code == 401) return "الراوتر رفض بيانات الدخول";
        if (e.code == 403) return "المستخدم مش عنده صلاحية rest-api";
        return "خطأ من الراوتر (كود " + e.code + ")";
    }

    static final SecureRandom RND = new SecureRandom();

    static String randomName(int len, String charset) {
        if (len < 3) len = 3;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(charset.charAt(RND.nextInt(charset.length())));
        return sb.toString();
    }
}
