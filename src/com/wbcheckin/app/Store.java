package com.wbcheckin.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Tiny local state layer. Everything lives in the app-private SharedPreferences
 * file, so the APK needs no database, no files and no AndroidX.
 */
public final class Store {

    public static final String REGION_CN = "CN";
    public static final String REGION_GLOBAL = "GLOBAL";
    public static final String STATUS_OK = "ok";
    public static final String STATUS_ALREADY = "already";
    public static final String STATUS_FAIL = "fail";

    private static final String PREF = "wb";
    private static final int HISTORY_CAP = 180;
    private static final String K_CRED = "cred";
    private static final String K_AUTH_EXPIRED = "auth_expired";
    private static final String K_BALANCE_BITS = "balance_bits";
    private static final String K_BALANCE_AT = "balance_at";
    private static final String K_HISTORY = "history";
    private static final String K_LAST_DATE = "last_checkin_date";
    private static final String K_LAST_TIME = "last_checkin_time";
    private static final String K_LAST_STATUS = "last_checkin_status";
    private static final String K_LAST_ERROR = "last_error";
    private static final String K_RETRY = "retry_count";
    private static final String K_LAST_ATTEMPT = "last_attempt_at";
    private static final String K_LAST_FAIL_AT = "last_fail_at";
    private static final String K_LAST_FAIL_DATE = "last_fail_date";
    private static final String K_NEXT_ALARM = "next_alarm_at";
    private static final String K_PENDING_STATE = "pending_state";
    private static final String K_PENDING_REALM = "pending_realm";
    private static final String K_PENDING_DEADLINE = "pending_deadline";
    private static final String K_PERM_PROMPTED = "perm_prompted";
    private static final String K_BATTERY_PROMPTED = "battery_prompted";
    private static final String K_NOTIF_ASKED = "notif_asked";

    private Store() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** One WorkBuddy credential; expiresAt is epoch seconds. */
    public static final class Cred {
        public String region = REGION_CN;
        public String accessToken = "";
        public String refreshToken = "";
        public long expiresAt = 0L;
        public String domain = "https://copilot.tencent.com";
        public String uid = "";
        public String nickname = "";
        public String enterpriseId = "";
        public String source = "oauth";

        public boolean isGlobal() {
            return REGION_GLOBAL.equals(region);
        }

        public String chatBase() {
            return isGlobal() ? "https://www.workbuddy.ai" : "https://copilot.tencent.com";
        }

        public String billingBase() {
            return isGlobal() ? "https://www.workbuddy.ai" : "https://www.codebuddy.cn";
        }

        public String origin() {
            return isGlobal() ? "https://www.workbuddy.ai" : "https://www.codebuddy.cn";
        }

        public String displayName() {
            if (nickname != null && !nickname.trim().isEmpty()) return nickname.trim();
            if (uid != null && !uid.isEmpty()) return uid.length() > 8 ? uid.substring(0, 8) : uid;
            return isGlobal() ? "国际版账号" : "国内版账号";
        }

        public String regionLabel() {
            return isGlobal() ? "国际版" : "国内版";
        }
    }

    /** One persisted check-in attempt. */
    public static final class Record {
        public long t;
        public String date;
        public String status;
        public String message;
        public double balance = -1.0;
        public String source;

        public boolean ok() {
            return STATUS_OK.equals(status) || STATUS_ALREADY.equals(status);
        }

        public String statusLabel() {
            if (STATUS_OK.equals(status)) return "成功";
            if (STATUS_ALREADY.equals(status)) return "已签";
            return "失败";
        }
    }

    // ---------------------------------------------------------------- credentials

    public static Cred cred(Context c) {
        String raw = sp(c).getString(K_CRED, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Cred x = new Cred();
            x.region = o.optString("region", REGION_CN);
            if (!REGION_GLOBAL.equals(x.region)) x.region = REGION_CN;
            x.accessToken = o.optString("accessToken", "");
            x.refreshToken = o.optString("refreshToken", "");
            x.expiresAt = o.optLong("expiresAt", 0L);
            x.domain = o.optString("domain", x.chatBase());
            x.uid = o.optString("uid", "");
            x.nickname = o.optString("nickname", "");
            x.enterpriseId = o.optString("enterpriseId", "");
            x.source = o.optString("source", "oauth");
            if (x.accessToken.isEmpty()) return null;
            return x;
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeCred(Context c, Cred x) {
        JSONObject o = new JSONObject();
        try {
            o.put("region", x.region);
            o.put("accessToken", x.accessToken);
            o.put("refreshToken", x.refreshToken);
            o.put("expiresAt", x.expiresAt);
            o.put("domain", x.domain);
            o.put("uid", x.uid);
            o.put("nickname", x.nickname);
            o.put("enterpriseId", x.enterpriseId == null ? "" : x.enterpriseId);
            o.put("source", x.source);
        } catch (Exception ignored) {
        }
        sp(c).edit().putString(K_CRED, o.toString()).apply();
    }

    public static void saveCred(Context c, Cred x) {
        writeCred(c, x);
    }

    public static boolean authExpired(Context c) {
        return sp(c).getBoolean(K_AUTH_EXPIRED, false);
    }

    public static void setAuthExpired(Context c, boolean v) {
        sp(c).edit().putBoolean(K_AUTH_EXPIRED, v).apply();
    }

    /** Saves a fresh login; clears account data only when the account changed. */
    public static void login(Context c, Cred n) {
        Cred old = cred(c);
        boolean changed = old == null
                || !old.uid.equals(n.uid)
                || !old.region.equals(n.region);
        SharedPreferences.Editor e = sp(c).edit();
        if (changed) {
            e.remove(K_HISTORY)
                    .remove(K_BALANCE_BITS).remove(K_BALANCE_AT)
                    .remove(K_LAST_DATE).remove(K_LAST_TIME).remove(K_LAST_STATUS)
                    .remove(K_LAST_ERROR).remove(K_RETRY).remove(K_LAST_ATTEMPT)
                    .remove(K_LAST_FAIL_AT).remove(K_LAST_FAIL_DATE)
                    .remove(K_NEXT_ALARM);
        }
        e.putBoolean(K_AUTH_EXPIRED, false);
        e.remove(K_PENDING_STATE).remove(K_PENDING_REALM).remove(K_PENDING_DEADLINE);
        // A fresh browser authorization gets a fresh catch-up chance today,
        // even when the same account had failed earlier.
        e.remove(K_LAST_ERROR).remove(K_RETRY).remove(K_LAST_ATTEMPT)
                .remove(K_LAST_FAIL_AT).remove(K_LAST_FAIL_DATE).remove(K_NEXT_ALARM);
        e.apply();
        writeCred(c, n);
    }

    // ---------------------------------------------------------------- pending login

    public static void setPendingLogin(Context c, String state, String realm, long deadline) {
        sp(c).edit()
                .putString(K_PENDING_STATE, state)
                .putString(K_PENDING_REALM, realm)
                .putLong(K_PENDING_DEADLINE, deadline)
                .apply();
    }

    public static String pendingState(Context c) {
        return sp(c).getString(K_PENDING_STATE, "");
    }

    public static String pendingRealm(Context c) {
        return sp(c).getString(K_PENDING_REALM, REGION_CN);
    }

    public static long pendingDeadline(Context c) {
        return sp(c).getLong(K_PENDING_DEADLINE, 0L);
    }

    public static void clearPendingLogin(Context c) {
        sp(c).edit().remove(K_PENDING_STATE).remove(K_PENDING_REALM).remove(K_PENDING_DEADLINE).apply();
    }

    // ---------------------------------------------------------------- balance

    public static double balance(Context c) {
        SharedPreferences p = sp(c);
        if (!p.contains(K_BALANCE_BITS)) return -1.0;
        return Double.longBitsToDouble(p.getLong(K_BALANCE_BITS, 0L));
    }

    public static long balanceAt(Context c) {
        return sp(c).getLong(K_BALANCE_AT, 0L);
    }

    public static void setBalance(Context c, double value, long at) {
        sp(c).edit()
                .putLong(K_BALANCE_BITS, Double.doubleToRawLongBits(value))
                .putLong(K_BALANCE_AT, at)
                .apply();
    }

    public static String formatBalance(double value) {
        if (Double.isInfinite(value)) return "∞";
        if (value < 0) return "--";
        DecimalFormat f = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        return f.format(value);
    }

    // ---------------------------------------------------------------- check-in status

    public static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static String lastCheckinDate(Context c) {
        return sp(c).getString(K_LAST_DATE, "");
    }

    public static long lastCheckinTime(Context c) {
        return sp(c).getLong(K_LAST_TIME, 0L);
    }

    public static String lastCheckinStatus(Context c) {
        return sp(c).getString(K_LAST_STATUS, "");
    }

    public static boolean hasSuccessToday(Context c) {
        return today().equals(lastCheckinDate(c));
    }

    public static void markCheckin(Context c, String status, long time) {
        sp(c).edit()
                .putString(K_LAST_DATE, today())
                .putLong(K_LAST_TIME, time)
                .putString(K_LAST_STATUS, status)
                .putString(K_LAST_ERROR, "")
                .putInt(K_RETRY, 0)
                .putString(K_LAST_FAIL_DATE, "")
                .apply();
    }

    public static String lastError(Context c) {
        return sp(c).getString(K_LAST_ERROR, "");
    }

    public static void setLastError(Context c, String msg) {
        sp(c).edit().putString(K_LAST_ERROR, msg == null ? "" : msg).apply();
    }

    public static int retryCount(Context c) {
        return sp(c).getInt(K_RETRY, 0);
    }

    public static void setRetryCount(Context c, int value) {
        sp(c).edit().putInt(K_RETRY, value).apply();
    }

    public static long lastAttemptAt(Context c) {
        return sp(c).getLong(K_LAST_ATTEMPT, 0L);
    }

    public static void setLastAttemptAt(Context c, long value) {
        sp(c).edit().putLong(K_LAST_ATTEMPT, value).apply();
    }

    public static long lastFailAt(Context c) {
        return sp(c).getLong(K_LAST_FAIL_AT, 0L);
    }

    public static String lastFailDate(Context c) {
        return sp(c).getString(K_LAST_FAIL_DATE, "");
    }

    public static void setFinalFailure(Context c, long time) {
        sp(c).edit()
                .putLong(K_LAST_FAIL_AT, time)
                .putString(K_LAST_FAIL_DATE, today())
                .putInt(K_RETRY, 0)
                .apply();
    }

    // ---------------------------------------------------------------- history

    private static List<Record> readAscending(Context c) {
        List<Record> list = new ArrayList<>();
        String raw = sp(c).getString(K_HISTORY, "[]");
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Record r = new Record();
                r.t = o.optLong("t", 0L);
                r.date = o.optString("d", "");
                r.status = o.optString("s", STATUS_FAIL);
                r.message = o.optString("m", "");
                r.balance = o.optDouble("b", -1.0);
                r.source = o.optString("src", "auto");
                list.add(r);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static void writeAscending(Context c, List<Record> list) {
        JSONArray a = new JSONArray();
        for (Record r : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("t", r.t);
                o.put("d", r.date);
                o.put("s", r.status);
                o.put("m", r.message);
                o.put("b", r.balance);
                o.put("src", r.source);
            } catch (Exception ignored) {
            }
            a.put(o);
        }
        sp(c).edit().putString(K_HISTORY, a.toString()).apply();
    }

    /** Newest first, for display. */
    public static List<Record> history(Context c) {
        List<Record> asc = readAscending(c);
        List<Record> out = new ArrayList<>(asc.size());
        for (int i = asc.size() - 1; i >= 0; i--) out.add(asc.get(i));
        return out;
    }

    public static Record lastRecord(Context c) {
        List<Record> asc = readAscending(c);
        return asc.isEmpty() ? null : asc.get(asc.size() - 1);
    }

    public static boolean hasRecordForToday(Context c, String status) {
        String today = today();
        List<Record> list = readAscending(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            Record r = list.get(i);
            if (today.equals(r.date) && status.equals(r.status)) return true;
        }
        return false;
    }

    public static void addRecord(Context c, Record r) {
        List<Record> list = readAscending(c);
        list.add(r);
        while (list.size() > HISTORY_CAP) list.remove(0);
        writeAscending(c, list);
    }

    // ---------------------------------------------------------------- alarm + permission flags

    public static long nextAlarmAt(Context c) {
        return sp(c).getLong(K_NEXT_ALARM, 0L);
    }

    public static void setNextAlarmAt(Context c, long value) {
        sp(c).edit().putLong(K_NEXT_ALARM, value).apply();
    }

    public static boolean permPrompted(Context c) {
        return sp(c).getBoolean(K_PERM_PROMPTED, false);
    }

    public static void setPermPrompted(Context c, boolean v) {
        sp(c).edit().putBoolean(K_PERM_PROMPTED, v).apply();
    }

    public static boolean batteryPrompted(Context c) {
        return sp(c).getBoolean(K_BATTERY_PROMPTED, false);
    }

    public static void setBatteryPrompted(Context c, boolean v) {
        sp(c).edit().putBoolean(K_BATTERY_PROMPTED, v).apply();
    }

    public static boolean notifAsked(Context c) {
        return sp(c).getBoolean(K_NOTIF_ASKED, false);
    }

    public static void setNotifAsked(Context c, boolean v) {
        sp(c).edit().putBoolean(K_NOTIF_ASKED, v).apply();
    }

    // ---------------------------------------------------------------- formatting

    public static String clock(long t) {
        if (t <= 0) return "--:--:--";
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(t));
    }

    public static String stamp(long t) {
        if (t <= 0) return "--";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(t));
    }

    public static String dateShort(long t) {
        if (t <= 0) return "--";
        return new SimpleDateFormat("MM-dd", Locale.US).format(new Date(t));
    }

    public static String timeOnly(long t) {
        if (t <= 0) return "--:--";
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(t));
    }

    /** HH:MM remaining, clamped at zero. */
    public static String countdown(long ms) {
        if (ms < 0) ms = 0;
        long totalMinutes = (ms + 59_999L) / 60_000L;
        long h = totalMinutes / 60;
        long m = totalMinutes % 60;
        return String.format(Locale.US, "%02d:%02d", h, m);
    }
}
