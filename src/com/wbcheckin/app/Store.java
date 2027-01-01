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
 *
 * Multi-account: every signed-in WorkBuddy account is one entry in the
 * "accounts" JSON array, carrying its own tokens AND its own check-in state
 * (balance, today's result, retry counter, expiry flag). A single-credential
 * install from v1.0.0 is migrated transparently on first read.
 */
public final class Store {

    public static final String REGION_CN = "CN";
    public static final String REGION_GLOBAL = "GLOBAL";
    public static final String STATUS_OK = "ok";
    public static final String STATUS_ALREADY = "already";
    public static final String STATUS_FAIL = "fail";

    private static final String PREF = "wb";
    private static final int HISTORY_CAP = 180;
    private static final int MAX_ACCOUNTS = 8;
    private static final String K_ACCOUNTS = "accounts";
    private static final String K_ACTIVE = "active_id";
    private static final String K_HISTORY = "history";
    private static final String K_NEXT_ALARM = "next_alarm_at";
    private static final String K_LAST_ATTEMPT = "last_attempt_at";
    private static final String K_PENDING_STATE = "pending_state";
    private static final String K_PENDING_REALM = "pending_realm";
    private static final String K_PENDING_DEADLINE = "pending_deadline";
    private static final String K_PERM_PROMPTED = "perm_prompted";
    private static final String K_BATTERY_PROMPTED = "battery_prompted";
    private static final String K_NOTIF_ASKED = "notif_asked";

    // v1.0.0 legacy keys, migrated once then removed.
    private static final String K_CRED = "cred";
    private static final String K_AUTH_EXPIRED = "auth_expired";
    private static final String K_BALANCE_BITS = "balance_bits";
    private static final String K_BALANCE_AT = "balance_at";
    private static final String K_LAST_DATE = "last_checkin_date";
    private static final String K_LAST_TIME = "last_checkin_time";
    private static final String K_LAST_STATUS = "last_checkin_status";
    private static final String K_LAST_ERROR = "last_error";
    private static final String K_RETRY = "retry_count";
    private static final String K_LAST_FAIL_AT = "last_fail_at";
    private static final String K_LAST_FAIL_DATE = "last_fail_date";

    private Store() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** One WorkBuddy account: tokens + its own per-account check-in state. */
    public static final class Cred {
        public String id = "";
        public String region = REGION_CN;
        public String accessToken = "";
        public String refreshToken = "";
        public long expiresAt = 0L;
        public String domain = "https://copilot.tencent.com";
        public String uid = "";
        public String nickname = "";
        public String enterpriseId = "";
        public String source = "oauth";
        // Per-account runtime state, persisted with the account.
        public double balance = -1.0;
        public long balanceAt = 0L;
        public String lastDate = "";
        public long lastTime = 0L;
        public String lastStatus = "";
        public String lastError = "";
        public int retry = 0;
        public String failDate = "";
        public boolean authExpired = false;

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

        public String stableId() {
            if (id != null && !id.isEmpty()) return id;
            if (uid != null && !uid.isEmpty()) return region + ":" + uid;
            return region + ":" + Integer.toHexString((domain + "|" + uid + "|" + refreshToken).hashCode());
        }

        public boolean hasSuccessToday() {
            return today().equals(lastDate)
                    && (STATUS_OK.equals(lastStatus) || STATUS_ALREADY.equals(lastStatus));
        }

        public boolean finallyFailedToday() {
            return today().equals(failDate);
        }

        public String todayStatusLabel() {
            if (authExpired) return "已过期";
            if (hasSuccessToday()) {
                return STATUS_ALREADY.equals(lastStatus) ? "已签" : "成功";
            }
            if (finallyFailedToday()) return "失败";
            if (retry > 0) return "重试中";
            return "待签";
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
        public String accountId = "";
        public String accountName = "";

        public boolean ok() {
            return STATUS_OK.equals(status) || STATUS_ALREADY.equals(status);
        }

        public String statusLabel() {
            if (STATUS_OK.equals(status)) return "成功";
            if (STATUS_ALREADY.equals(status)) return "已签";
            return "失败";
        }
    }

    // ---------------------------------------------------------------- accounts

    private static JSONObject serialize(Cred x) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", x.stableId());
            o.put("region", x.region);
            o.put("accessToken", x.accessToken);
            o.put("refreshToken", x.refreshToken);
            o.put("expiresAt", x.expiresAt);
            o.put("domain", x.domain);
            o.put("uid", x.uid);
            o.put("nickname", x.nickname);
            o.put("enterpriseId", x.enterpriseId == null ? "" : x.enterpriseId);
            o.put("source", x.source);
            o.put("balance", x.balance);
            o.put("balanceAt", x.balanceAt);
            o.put("lastDate", x.lastDate);
            o.put("lastTime", x.lastTime);
            o.put("lastStatus", x.lastStatus);
            o.put("lastError", x.lastError == null ? "" : x.lastError);
            o.put("retry", x.retry);
            o.put("failDate", x.failDate);
            o.put("authExpired", x.authExpired);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static Cred deserialize(JSONObject o) {
        Cred x = new Cred();
        x.id = o.optString("id", "");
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
        x.balance = o.optDouble("balance", -1.0);
        x.balanceAt = o.optLong("balanceAt", 0L);
        x.lastDate = o.optString("lastDate", "");
        x.lastTime = o.optLong("lastTime", 0L);
        x.lastStatus = o.optString("lastStatus", "");
        x.lastError = o.optString("lastError", "");
        x.retry = o.optInt("retry", 0);
        x.failDate = o.optString("failDate", "");
        x.authExpired = o.optBoolean("authExpired", false);
        if (x.id == null || x.id.isEmpty()) x.id = x.stableId();
        return x;
    }

    private static List<Cred> parseAccounts(Context c) {
        List<Cred> list = new ArrayList<>();
        SharedPreferences p = sp(c);
        String raw = p.getString(K_ACCOUNTS, "");
        if (raw == null || raw.isEmpty()) {
            return migrateLegacy(c);
        }
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Cred x = deserialize(o);
                if (x.accessToken.isEmpty()) continue;
                list.add(x);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    /** v1.0.0 stored one credential plus global state keys; lift both into the new shape. */
    private static List<Cred> migrateLegacy(Context c) {
        List<Cred> list = new ArrayList<>();
        SharedPreferences p = sp(c);
        String raw = p.getString(K_CRED, "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONObject o = new JSONObject(raw);
                Cred x = deserialize(o);
                if (!x.accessToken.isEmpty()) {
                    x.id = x.stableId();
                    x.balance = Double.longBitsToDouble(p.getLong(K_BALANCE_BITS,
                            Double.doubleToRawLongBits(-1.0)));
                    x.balanceAt = p.getLong(K_BALANCE_AT, 0L);
                    x.lastDate = p.getString(K_LAST_DATE, "");
                    x.lastTime = p.getLong(K_LAST_TIME, 0L);
                    x.lastStatus = p.getString(K_LAST_STATUS, "");
                    x.lastError = p.getString(K_LAST_ERROR, "");
                    x.retry = p.getInt(K_RETRY, 0);
                    x.failDate = p.getString(K_LAST_FAIL_DATE, "");
                    x.authExpired = p.getBoolean(K_AUTH_EXPIRED, false);
                    list.add(x);
                }
            } catch (Exception ignored) {
            }
        }
        writeAccounts(c, list);
        if (!list.isEmpty()) {
            p.edit().putString(K_ACTIVE, list.get(0).id).apply();
        }
        // Legacy keys are no longer read; remove them to keep the file small.
        p.edit().remove(K_CRED).remove(K_AUTH_EXPIRED).remove(K_BALANCE_BITS)
                .remove(K_BALANCE_AT).remove(K_LAST_DATE).remove(K_LAST_TIME)
                .remove(K_LAST_STATUS).remove(K_LAST_ERROR).remove(K_RETRY)
                .remove(K_LAST_FAIL_AT).remove(K_LAST_FAIL_DATE).apply();
        return list;
    }

    private static void writeAccounts(Context c, List<Cred> list) {
        JSONArray a = new JSONArray();
        for (Cred x : list) a.put(serialize(x));
        sp(c).edit().putString(K_ACCOUNTS, a.toString()).apply();
    }

    /** Every signed-in account, in insertion order. */
    public static List<Cred> accounts(Context c) {
        return parseAccounts(c);
    }

    public static int count(Context c) {
        return parseAccounts(c).size();
    }

    public static boolean hasAccounts(Context c) {
        return !parseAccounts(c).isEmpty();
    }

    public static boolean allAuthExpired(Context c) {
        List<Cred> list = parseAccounts(c);
        if (list.isEmpty()) return false;
        for (Cred x : list) if (!x.authExpired) return false;
        return true;
    }

    public static boolean allDoneToday(Context c) {
        List<Cred> list = parseAccounts(c);
        if (list.isEmpty()) return false;
        for (Cred x : list) if (!x.hasSuccessToday()) return false;
        return true;
    }

    /** True when at least one account still owes today's check-in. */
    public static boolean anyAccountPending(Context c) {
        for (Cred x : parseAccounts(c)) {
            if (!x.authExpired && !x.hasSuccessToday() && !x.finallyFailedToday()) return true;
        }
        return false;
    }

    /** The account in use (active selection, falling back to the first). */
    public static Cred cred(Context c) {
        List<Cred> list = parseAccounts(c);
        if (list.isEmpty()) return null;
        String active = sp(c).getString(K_ACTIVE, "");
        for (Cred x : list) if (x.id.equals(active)) return x;
        return list.get(0);
    }

    public static Cred credById(Context c, String id) {
        if (id == null || id.isEmpty()) return cred(c);
        for (Cred x : parseAccounts(c)) if (x.id.equals(id)) return x;
        return null;
    }

    public static String activeId(Context c) {
        Cred x = cred(c);
        return x == null ? "" : x.id;
    }

    public static void setActive(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        sp(c).edit().putString(K_ACTIVE, id).apply();
    }

    /**
     * Upserts an account by id (tokens refresh path). Does not change which
     * account is active; adding a *new* account should go through login().
     */
    public static void saveCred(Context c, Cred x) {
        if (x == null || x.accessToken.isEmpty()) return;
        List<Cred> list = parseAccounts(c);
        String id = x.stableId();
        x.id = id;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                list.set(i, x);
                writeAccounts(c, list);
                return;
            }
        }
        if (list.size() >= MAX_ACCOUNTS) list.remove(list.size() - 1);
        list.add(x);
        writeAccounts(c, list);
    }

    /** Adds or replaces an account after a fresh browser authorization and makes it active. */
    public static void login(Context c, Cred n) {
        if (n == null || n.accessToken.isEmpty()) return;
        List<Cred> list = parseAccounts(c);
        String id = n.stableId();
        n.id = id;
        int index = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                index = i;
                break;
            }
        }
        if (index >= 0) {
            // Re-auth of an existing account keeps its history; state resets.
            n.balance = list.get(index).balance;
            n.balanceAt = list.get(index).balanceAt;
            list.set(index, n);
        } else {
            if (list.size() >= MAX_ACCOUNTS) list.remove(list.size() - 1);
            list.add(n);
        }
        writeAccounts(c, list);
        SharedPreferences.Editor e = sp(c).edit();
        e.putString(K_ACTIVE, id);
        e.remove(K_PENDING_STATE).remove(K_PENDING_REALM).remove(K_PENDING_DEADLINE);
        e.apply();
    }

    public static void deleteAccount(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        List<Cred> list = parseAccounts(c);
        List<Cred> remaining = new ArrayList<>();
        for (Cred x : list) if (!x.id.equals(id)) remaining.add(x);
        writeAccounts(c, remaining);
        if (id.equals(sp(c).getString(K_ACTIVE, ""))) {
            if (!remaining.isEmpty()) {
                sp(c).edit().putString(K_ACTIVE, remaining.get(0).id).apply();
            } else {
                sp(c).edit().remove(K_ACTIVE).apply();
            }
        }
    }

    /** Writes one account's mutated state back into the stored array. */
    public static void persist(Context c, Cred x) {
        if (x == null) return;
        saveCred(c, x);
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

    // ---------------------------------------------------------------- per-account balance

    public static double balance(Context c) {
        Cred x = cred(c);
        return x == null ? -1.0 : x.balance;
    }

    public static long balanceAt(Context c) {
        Cred x = cred(c);
        return x == null ? 0L : x.balanceAt;
    }

    public static void setBalance(Context c, Cred x, double value, long at) {
        if (x == null) return;
        x.balance = value;
        x.balanceAt = at;
        persist(c, x);
    }

    public static String formatBalance(double value) {
        if (Double.isInfinite(value)) return "∞";
        if (value < 0) return "--";
        DecimalFormat f = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        return f.format(value);
    }

    // ---------------------------------------------------------------- check-in helpers

    public static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static boolean hasSuccessToday(Context c) {
        Cred x = cred(c);
        return x != null && x.hasSuccessToday();
    }

    public static boolean authExpired(Context c) {
        Cred x = cred(c);
        return x != null && x.authExpired;
    }

    public static void markCheckin(Context c, Cred x, String status, long time) {
        if (x == null) return;
        x.lastDate = today();
        x.lastTime = time;
        x.lastStatus = status;
        x.lastError = "";
        x.retry = 0;
        x.failDate = "";
        persist(c, x);
    }

    public static void setRetryCount(Context c, Cred x, int value) {
        if (x == null) return;
        x.retry = value;
        persist(c, x);
    }

    public static void setAuthExpired(Context c, Cred x, boolean v) {
        if (x == null) return;
        x.authExpired = v;
        if (v) x.retry = 0;
        persist(c, x);
    }

    public static void setFinalFailure(Context c, Cred x, long time) {
        if (x == null) return;
        x.failDate = today();
        x.retry = 0;
        x.lastTime = time;
        persist(c, x);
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
                r.accountId = o.optString("acc", "");
                r.accountName = o.optString("accName", "");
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
                o.put("acc", r.accountId == null ? "" : r.accountId);
                o.put("accName", r.accountName == null ? "" : r.accountName);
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

    public static boolean hasRecordForToday(Context c, Cred x, String status) {
        if (x == null) return false;
        String today = today();
        List<Record> list = readAscending(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            Record r = list.get(i);
            if (today.equals(r.date) && status.equals(r.status) && x.id.equals(r.accountId)) return true;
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

    public static long lastAttemptAt(Context c) {
        return sp(c).getLong(K_LAST_ATTEMPT, 0L);
    }

    public static void setLastAttemptAt(Context c, long value) {
        sp(c).edit().putLong(K_LAST_ATTEMPT, value).apply();
    }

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
