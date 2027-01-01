package com.wbcheckin.app;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The small slice of WorkBuddy's wire protocol this app needs:
 * browser OAuth (CLI state/token polling), token refresh, daily check-in and
 * credit balance. Headers mirror the reference desktop/CLI clients.
 */
public final class WorkBuddy {

    public static final String CN_CHAT_BASE = "https://copilot.tencent.com";
    public static final String CN_BILLING_BASE = "https://www.codebuddy.cn";
    public static final String GLOBAL_BASE = "https://www.workbuddy.ai";
    private static final String CLIENT_UA = "CLI/2.63.2 CodeBuddy/2.63.2";
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;
    private static final int MAX_RESPONSE = 512 * 1024;

    private WorkBuddy() {
    }

    public static final class AuthException extends Exception {
        public AuthException(String message) {
            super(message);
        }
    }

    public static final class CheckinOutcome {
        public final boolean ok;
        public final boolean already;
        public final String message;

        CheckinOutcome(boolean ok, boolean already, String message) {
            this.ok = ok;
            this.already = already;
            this.message = message;
        }
    }

    public static final class Session {
        public final String state;
        public final String authUrl;

        Session(String state, String authUrl) {
            this.state = state;
            this.authUrl = authUrl;
        }
    }

    public static final class Poll {
        public static final int PENDING = 0;
        public static final int DONE = 1;
        public static final int FAILED = 2;

        public final int status;
        public final Store.Cred cred;
        public final String message;

        private Poll(int status, Store.Cred cred, String message) {
            this.status = status;
            this.cred = cred;
            this.message = message;
        }

        static Poll pending() {
            return new Poll(PENDING, null, "");
        }

        static Poll done(Store.Cred c) {
            return new Poll(DONE, c, "");
        }

        static Poll failed(String message) {
            return new Poll(FAILED, null, message);
        }
    }

    public enum Realm {
        CN("国内版", CN_CHAT_BASE, CN_BILLING_BASE, "WorkBuddy/5.5.6", Store.REGION_CN),
        GLOBAL("国际版", GLOBAL_BASE, GLOBAL_BASE, "WorkBuddy/5.5.2", Store.REGION_GLOBAL);

        public final String label;
        public final String base;
        public final String origin;
        public final String userAgent;
        public final String region;

        Realm(String label, String base, String origin, String userAgent, String region) {
            this.label = label;
            this.base = base;
            this.origin = origin;
            this.userAgent = userAgent;
            this.region = region;
        }

        public static Realm fromRegion(String region) {
            return Store.REGION_GLOBAL.equals(region) ? GLOBAL : CN;
        }
    }

    private static final class Resp {
        final int status;
        final String text;

        Resp(int status, String text) {
            this.status = status;
            this.text = text;
        }
    }

    private static final class Env {
        final int code;
        final String msg;
        final JSONObject doc;

        Env(int code, String msg, JSONObject doc) {
            this.code = code;
            this.msg = msg;
            this.doc = doc;
        }

        JSONObject data() {
            JSONObject d = doc.optJSONObject("data");
            return d == null ? new JSONObject() : d;
        }
    }

    // ------------------------------------------------------------------ transport

    private static Resp http(String url, String method, Map<String, String> headers, String body) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Connection", "close");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int status = conn.getResponseCode();
            InputStream in = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
            String text = readLimited(in);
            return new Resp(status, text);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readLimited(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                if (bos.size() + n > MAX_RESPONSE) throw new IOException("服务响应过大");
                bos.write(buf, 0, n);
            }
            return bos.toString("UTF-8");
        }
    }

    private static Env envelope(Resp r) throws IOException {
        String text = r.text == null ? "" : r.text;
        try {
            JSONObject doc = new JSONObject(text);
            int code = doc.has("code") ? doc.optInt("code", 0) : 0;
            return new Env(code, doc.optString("msg", ""), doc);
        } catch (Exception e) {
            String cut = text.replace('\n', ' ').trim();
            if (cut.length() > 100) cut = cut.substring(0, 100) + "…";
            throw new IOException("服务返回非 JSON（HTTP " + r.status + "）" + cut);
        }
    }

    private static Map<String, String> commonHeaders(Store.Cred c) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json, text/plain, */*");
        h.put("X-Requested-With", "XMLHttpRequest");
        h.put("Origin", c.origin());
        h.put("Referer", c.origin() + "/");
        h.put("User-Agent", CLIENT_UA);
        return h;
    }

    private static Map<String, String> billingHeaders(Store.Cred c) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Authorization", "Bearer " + c.accessToken);
        h.put("Accept", "application/json");
        h.put("Content-Type", "application/json");
        if (c.uid != null && !c.uid.isEmpty()) h.put("X-User-Id", c.uid);
        if (c.enterpriseId != null && !c.enterpriseId.isEmpty()) {
            h.put("X-Enterprise-Id", c.enterpriseId);
            h.put("X-Tenant-Id", c.enterpriseId);
        }
        if (c.domain != null && !c.domain.isEmpty()) h.put("X-Domain", c.domain);
        return h;
    }

    private static Map<String, String> refreshHeaders(Store.Cred c) {
        Map<String, String> h = commonHeaders(c);
        h.put("X-Refresh-Token", c.refreshToken);
        h.put("X-Auth-Refresh-Source", "workbuddy");
        if (c.enterpriseId != null && !c.enterpriseId.isEmpty()) {
            h.put("X-Enterprise-Id", c.enterpriseId);
        }
        return h;
    }

    // ------------------------------------------------------------------ auth

    private static boolean authFailure(int httpStatus, Env env) {
        if (httpStatus == 401) return true;
        String low = env.msg == null ? "" : env.msg.toLowerCase(Locale.ROOT);
        if (low.contains("session") || low.contains("offline user") || low.contains("unauthorized")
                || low.contains("invalid token") || low.contains("token expired") || low.contains("token expired")
                || low.contains("登录过期") || low.contains("登录已过期") || low.contains("未登录")
                || low.contains("token失效") || low.contains("token 失效") || low.contains("12153")) {
            return true;
        }
        return httpStatus == 403 && (low.contains("token") || low.contains("auth") || low.contains("session"));
    }

    private static boolean authBusinessCode(int code, String msg) {
        String low = msg == null ? "" : msg.toLowerCase(Locale.ROOT);
        if (low.contains("session") || low.contains("offline user") || low.contains("登录")
                || low.contains("token") || low.contains("unauthorized") || low.contains("12153")) {
            return true;
        }
        return code == 401 || code == 12153;
    }

    /** Refreshes the access token and persists the rotated credential. */
    public static Store.Cred refresh(Context ctx, Store.Cred c) throws Exception {
        if (c.refreshToken == null || c.refreshToken.isEmpty()) {
            throw new AuthException("登录已过期，请重新连接 WorkBuddy");
        }
        Resp r = http(c.chatBase() + "/v2/plugin/auth/token/refresh", "POST", refreshHeaders(c), "");
        Env env = envelope(r);
        if (env.code != 0) {
            throw new AuthException(env.msg.isEmpty() ? "登录已过期，请重新连接 WorkBuddy" : env.msg);
        }
        JSONObject root = env.data();
        if (root.optString("accessToken", "").isEmpty()) root = env.doc;
        String access = root.optString("accessToken", "");
        if (access.isEmpty()) throw new AuthException("刷新登录态失败，请重新连接");

        Store.Cred next = new Store.Cred();
        next.id = c.id;
        next.region = c.region;
        next.accessToken = root.optString("accessToken", access);
        String rt = root.optString("refreshToken", "");
        next.refreshToken = rt.isEmpty() ? c.refreshToken : rt;
        int expiresIn = root.optInt("expiresIn", 0);
        if (expiresIn > 0) {
            next.expiresAt = System.currentTimeMillis() / 1000L + expiresIn;
        } else {
            long exp = jwtLong(next.accessToken, "exp");
            next.expiresAt = exp > 0 ? exp : c.expiresAt;
        }
        String domain = root.optString("domain", "");
        next.domain = domain.isEmpty() ? c.domain : domain;
        next.uid = c.uid;
        next.nickname = c.nickname;
        next.enterpriseId = c.enterpriseId;
        next.source = c.source;
        Store.saveCred(ctx, next);
        c.accessToken = next.accessToken;
        c.refreshToken = next.refreshToken;
        c.expiresAt = next.expiresAt;
        c.domain = next.domain;
        return next;
    }

    private static Store.Cred ensureFresh(Context ctx, Store.Cred c) throws Exception {
        long now = System.currentTimeMillis() / 1000L;
        if (c.expiresAt > 0 && now >= c.expiresAt - 120L) {
            return refresh(ctx, c);
        }
        return c;
    }

    /** Billing/growth call with one transparent refresh-and-retry on auth failure. */
    private static Env billingCall(Context ctx, Store.Cred c, String url, String body) throws Exception {
        Store.Cred current = ensureFresh(ctx, c);
        Resp r = http(url, "POST", billingHeaders(current), body);
        if (r.status >= 500) throw new IOException("WorkBuddy 服务暂时不可用（HTTP " + r.status + "）");
        if (r.status == 429) throw new IOException("请求过于频繁，请稍后再试");
        Env env = envelope(r);
        if (authFailure(r.status, env) || (env.code != 0 && authBusinessCode(env.code, env.msg))) {
            Store.Cred refreshed = refresh(ctx, current);
            r = http(url, "POST", billingHeaders(refreshed), body);
            if (r.status >= 500) throw new IOException("WorkBuddy 服务暂时不可用（HTTP " + r.status + "）");
            if (r.status == 429) throw new IOException("请求过于频繁，请稍后再试");
            env = envelope(r);
            if (authFailure(r.status, env) || (env.code != 0 && authBusinessCode(env.code, env.msg))) {
                throw new AuthException(env.msg.isEmpty() ? "登录已过期，请重新连接 WorkBuddy" : env.msg);
            }
        }
        return env;
    }

    // ------------------------------------------------------------------ browser OAuth

    public static Session startLogin(Realm realm) throws Exception {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json, text/plain, */*");
        h.put("X-Requested-With", "XMLHttpRequest");
        h.put("User-Agent", realm.userAgent);
        h.put("Origin", realm.origin);
        h.put("Referer", realm.origin + "/");
        h.put("Content-Type", "application/json");
        Resp r = http(realm.base + "/v2/plugin/auth/state?platform=CLI", "POST", h, "{}");
        JSONObject root;
        try {
            root = new JSONObject(r.text);
        } catch (Exception e) {
            throw new IOException("授权服务返回异常（HTTP " + r.status + "）");
        }
        int code = root.optInt("code", -1);
        if (r.status < 200 || r.status >= 300 || (code != -1 && code != 0)) {
            throw new IOException(root.optString("msg", "授权服务返回异常 code=" + code));
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) throw new IOException("授权服务缺少 data");
        String state = data.optString("state", "");
        String authUrl = data.optString("authUrl", "");
        if (state.isEmpty() || authUrl.isEmpty()) throw new IOException("授权服务缺少 state/authUrl");
        return new Session(state, authUrl);
    }

    public static Poll pollLogin(String state, Realm realm) {
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Accept", "application/json, text/plain, */*");
            h.put("X-Requested-With", "XMLHttpRequest");
            h.put("User-Agent", realm.userAgent);
            h.put("Origin", realm.origin);
            h.put("Referer", realm.origin + "/");
            String encoded = URLEncoder.encode(state, "UTF-8");
            Resp r = http(realm.base + "/v2/plugin/auth/token?state=" + encoded, "GET", h, null);
            JSONObject root;
            try {
                root = new JSONObject(r.text);
            } catch (Exception e) {
                return Poll.pending();
            }
            int code = root.optInt("code", -1);
            if (code == 11217) return Poll.pending();
            if (r.status < 200 || r.status >= 300 || code != 0) {
                String msg = root.optString("msg", "");
                if (msg.isEmpty()) msg = "授权失败（code=" + code + "）";
                return Poll.failed(msg);
            }
            JSONObject data = root.optJSONObject("data");
            if (data == null) return Poll.pending();
            String token = data.optString("accessToken", "");
            if (token.isEmpty()) return Poll.pending();

            Store.Cred c = new Store.Cred();
            c.region = realm.region;
            c.accessToken = token;
            c.refreshToken = data.optString("refreshToken", "");
            c.expiresAt = data.optLong("expiresAt", 0L);
            if (c.expiresAt <= 0) {
                long exp = jwtLong(token, "exp");
                c.expiresAt = exp > 0 ? exp : 0L;
            }
            c.domain = data.optString("domain", "");
            if (c.domain.isEmpty()) {
                c.domain = realm == Realm.GLOBAL ? "www.workbuddy.ai" : CN_CHAT_BASE;
            }
            c.uid = jwtString(token, "sub");
            c.nickname = fetchNickname(realm, state, token);
            c.source = "oauth";
            return Poll.done(c);
        } catch (Exception e) {
            // The browser may still be open; transient network errors are polls, not failures.
            return Poll.pending();
        }
    }

    private static String fetchNickname(Realm realm, String state, String token) {
        try {
            Map<String, String> h = new LinkedHashMap<>();
            h.put("Accept", "application/json, text/plain, */*");
            h.put("X-Requested-With", "XMLHttpRequest");
            h.put("User-Agent", realm.userAgent);
            h.put("Origin", realm.origin);
            h.put("Referer", realm.origin + "/");
            h.put("Authorization", "Bearer " + token);
            Resp r = http(realm.base + "/v2/plugin/login/account?state=" + URLEncoder.encode(state, "UTF-8"), "GET", h, null);
            JSONObject root = new JSONObject(r.text);
            JSONObject data = root.optJSONObject("data");
            return data == null ? "" : data.optString("nickname", "");
        } catch (Exception e) {
            return "";
        }
    }

    private static JSONObject jwtPayload(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length < 2) return null;
            byte[] bytes = Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private static String jwtString(String token, String key) {
        JSONObject o = jwtPayload(token);
        return o == null ? "" : o.optString(key, "");
    }

    private static long jwtLong(String token, String key) {
        JSONObject o = jwtPayload(token);
        return o == null ? 0L : o.optLong(key, 0L);
    }

    // ------------------------------------------------------------------ check-in / credit

    private static boolean looksAlready(String message) {
        if (message == null) return false;
        String m = message.toLowerCase(Locale.ROOT);
        return m.contains("already") || message.contains("已签") || message.contains("已簽")
                || message.contains("重复") || message.contains("重複");
    }

    /** Daily check-in. A business refusal is returned as an outcome, not thrown. */
    public static CheckinOutcome checkin(Context ctx, Store.Cred c) throws Exception {
        Env env = billingCall(ctx, c, c.chatBase() + "/billing/meter/daily-checkin", "{}");
        if (env.code == 0) {
            String msg = env.msg == null ? "" : env.msg.trim();
            return new CheckinOutcome(true, false, msg.isEmpty() ? "签到成功" : msg);
        }
        String msg = env.msg == null ? "" : env.msg.trim();
        if (msg.isEmpty()) msg = "签到未成功（code=" + env.code + "）";
        return new CheckinOutcome(false, looksAlready(msg), msg);
    }

    /** Remaining credit, returned as Double.POSITIVE_INFINITY for uncapped enterprise quota. */
    public static double credits(Context ctx, Store.Cred c) throws Exception {
        if (!c.isGlobal() && c.enterpriseId != null && !c.enterpriseId.isEmpty()) {
            return enterpriseCredits(ctx, c);
        }
        return personalCredits(ctx, c);
    }

    private static double personalCredits(Context ctx, Store.Cred c) throws Exception {
        Date now = new Date();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
        String begin = fmt.format(now);
        String end = fmt.format(new Date(now.getTime() + 365L * 101 * 24 * 3600 * 1000));
        JSONObject body = new JSONObject();
        body.put("PageNumber", 1);
        body.put("PageSize", 100);
        body.put("ProductCode", "p_tcaca");
        JSONArray status = new JSONArray();
        status.put(0);
        status.put(3);
        body.put("Status", status);
        body.put("PackageEndTimeRangeBegin", begin);
        body.put("PackageEndTimeRangeEnd", end);

        Env env = billingCall(ctx, c, c.billingBase() + "/v2/billing/meter/get-user-resource", body.toString());
        if (env.code != 0) {
            throw new IOException(env.msg.isEmpty() ? "积分查询失败（code=" + env.code + "）" : env.msg);
        }
        JSONObject data = env.data();
        JSONObject response = data.optJSONObject("Response");
        JSONObject inner = response == null ? null : response.optJSONObject("Data");
        if (inner == null) inner = new JSONObject();
        JSONArray accounts = inner.optJSONArray("Accounts");
        double total = 0.0;
        if (accounts != null) {
            for (int i = 0; i < accounts.length(); i++) {
                JSONObject account = accounts.optJSONObject(i);
                if (account == null) continue;
                double size = account.optDouble("CycleCapacitySize", 0.0);
                double cycleRemain = account.optDouble("CycleCapacityRemain", 0.0);
                double cycleUsed = account.optDouble("CycleCapacityUsed", 0.0);
                double capacityRemain = account.optDouble("CapacityRemain", 0.0);
                double remain;
                if (size > 0) remain = cycleRemain;
                else if (cycleRemain > 0 || cycleUsed > 0) remain = cycleRemain;
                else remain = capacityRemain;
                if (remain > 0) total += remain;
            }
        }
        return total;
    }

    private static double enterpriseCredits(Context ctx, Store.Cred c) throws Exception {
        Env env = billingCall(ctx, c, c.billingBase() + "/v2/billing/meter/get-enterprise-user-usage", "");
        if (env.code != 0) {
            throw new IOException(env.msg.isEmpty() ? "企业积分查询失败（code=" + env.code + "）" : env.msg);
        }
        List<JSONObject> candidates = new ArrayList<>();
        JSONObject d1 = env.data().optJSONObject("data");
        if (d1 != null) candidates.add(d1);
        candidates.add(env.data());
        JSONObject d2 = env.doc.optJSONObject("data");
        if (d2 != null) candidates.add(d2);
        candidates.add(env.doc);

        Double limit = null;
        Double used = null;
        for (JSONObject src : candidates) {
            if (src.has("limitNum")) limit = src.optDouble("limitNum");
            else if (src.has("limit_num")) limit = src.optDouble("limit_num");
            else continue;
            used = src.has("credit") ? src.optDouble("credit") : src.optDouble("used_num");
            break;
        }
        if (limit == null) throw new IOException("企业积分返回中缺少额度字段");
        if (limit == -1.0) return Double.POSITIVE_INFINITY;
        if (used == null) throw new IOException("企业积分返回中缺少已用字段");
        double remain = limit - used;
        return Math.max(0.0, remain);
    }
}
