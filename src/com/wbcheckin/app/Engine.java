package com.wbcheckin.app;

import android.content.Context;
import android.content.Intent;

import java.util.List;
import java.util.Locale;

/**
 * The small state machine around check-in and balance, now multi-account.
 *
 * One pass iterates every stored account sequentially (a handful of HTTP
 * requests — still far cheaper than any polling). Each account owns its own
 * today-result, retry counter and expiry flag, so one broken account never
 * blocks the others. All network work is serialized; the only background work
 * is the midnight alarm or an explicit user refresh.
 */
public final class Engine {

    public static final String ACTION_UPDATED = "com.wbcheckin.app.ACTION_UPDATED";
    public static final int RESULT_SKIP = 0;
    public static final int RESULT_SUCCESS = 1;
    public static final int RESULT_RETRY = 2;
    public static final int RESULT_FAIL = 3;
    public static final int RESULT_AUTH = 4;
    public static final int RESULT_NO_CRED = 5;

    /** Aggregate outcome of one multi-account pass. */
    public static final class Summary {
        public int total;
        public int done;       // already had a success today (skipped)
        public int success;    // checked in this pass
        public int already;    // server said already-checked-in
        public int retrying;   // scheduled for a later retry
        public int failed;     // final failure for today
        public int expired;    // auth expired, needs re-login

        public int okCount() {
            return done + success + already;
        }
    }

    private Engine() {
    }

    /** Called by the alarm receiver, service startup and catch-up. */
    public static synchronized Summary runScheduledCheckin(Context ctx, String source) {
        Summary s = doRunScheduled(ctx, source);
        Notifier.update(ctx);
        broadcast(ctx);
        return s;
    }

    private static Summary doRunScheduled(Context ctx, String source) {
        Summary s = new Summary();
        List<Store.Cred> list = Store.accounts(ctx);
        s.total = list.size();
        if (list.isEmpty()) return s;

        long now = System.currentTimeMillis();
        // Light throttle so boot + service-start + alarm don't all hit the wire.
        if (("service".equals(source) || "boot".equals(source) || "catchup".equals(source))
                && now - Store.lastAttemptAt(ctx) < 15_000L) {
            for (Store.Cred c : list) {
                if (c.hasSuccessToday()) s.done++;
                else if (c.authExpired) s.expired++;
                else if (c.finallyFailedToday()) s.failed++;
            }
            return s;
        }
        Store.setLastAttemptAt(ctx, now);

        int maxRetry = 0;
        boolean anyRetry = false;
        boolean anyRunnable = false;

        for (Store.Cred c : list) {
            if (c.hasSuccessToday()) {
                s.done++;
                continue;
            }
            if (c.authExpired) {
                s.expired++;
                continue;
            }
            if (c.finallyFailedToday()) {
                s.failed++;
                continue;
            }
            anyRunnable = true;
            runOne(ctx, c, source, s);
            if (c.retry > 0) {
                anyRetry = true;
                if (c.retry > maxRetry) maxRetry = c.retry;
            }
        }

        if (Store.allAuthExpired(ctx)) {
            Scheduler.cancel(ctx);
        } else if (anyRetry) {
            Scheduler.scheduleRetry(ctx, Math.max(1, Math.min(maxRetry, 2)));
        } else {
            // Tomorrow's alarm always stays booked, even on a fully-failed day.
            Scheduler.schedule(ctx);
        }
        if (!anyRunnable && !anyRetry) Scheduler.schedule(ctx);
        return s;
    }

    /** One account: check in, refresh its balance, persist its own state. */
    private static void runOne(Context ctx, Store.Cred c, String source, Summary s) {
        try {
            WorkBuddy.CheckinOutcome outcome = WorkBuddy.checkin(ctx, c);
            if (outcome.ok || outcome.already) {
                String status = outcome.ok ? Store.STATUS_OK : Store.STATUS_ALREADY;
                String message = friendlyMessage(status, outcome.message);
                double balance = c.balance;
                String balanceError = "";
                try {
                    balance = WorkBuddy.credits(ctx, c);
                    Store.setBalance(ctx, c, balance, System.currentTimeMillis());
                } catch (Exception e) {
                    balanceError = e.getMessage() == null ? "未知错误" : e.getMessage();
                }
                long t = System.currentTimeMillis();
                if (!Store.hasRecordForToday(ctx, c, status)) {
                    Store.Record r = new Store.Record();
                    r.t = t;
                    r.date = Store.today();
                    r.status = status;
                    r.message = message;
                    r.balance = balance;
                    r.source = source;
                    r.accountId = c.id;
                    r.accountName = c.displayName();
                    Store.addRecord(ctx, r);
                }
                Store.markCheckin(ctx, c, status, t);
                if (!balanceError.isEmpty()) {
                    c.lastError = "已签到，但积分刷新失败：" + clean(balanceError);
                    Store.persist(ctx, c);
                }
                if (outcome.ok) s.success++;
                else s.already++;
                return;
            }
            // Business refusal (not already-signed): treat as a failure with retries.
            failure(ctx, c, messageFor(outcome.message, "签到失败"), source, s);
        } catch (WorkBuddy.AuthException e) {
            authFailure(ctx, c, messageFor(e.getMessage(), "登录已过期，请重新连接"), s);
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg == null || msg.trim().isEmpty()) msg = "网络异常";
            failure(ctx, c, msg, source, s);
        }
    }

    private static void failure(Context ctx, Store.Cred c, String message, String source, Summary s) {
        String msg = messageFor(message, "签到失败");
        c.lastError = msg;
        int retry = c.retry + 1;
        if (retry < 3) {
            c.retry = retry;
            c.lastError = "未完成，稍后自动重试（" + retry + "/2）· " + msg;
            Store.persist(ctx, c);
            s.retrying++;
            return;
        }
        long now = System.currentTimeMillis();
        if (!Store.hasRecordForToday(ctx, c, Store.STATUS_FAIL)) {
            Store.Record r = new Store.Record();
            r.t = now;
            r.date = Store.today();
            r.status = Store.STATUS_FAIL;
            r.message = msg;
            r.balance = c.balance;
            r.source = source;
            r.accountId = c.id;
            r.accountName = c.displayName();
            Store.addRecord(ctx, r);
        }
        Store.setFinalFailure(ctx, c, now);
        c.lastError = msg;
        Store.persist(ctx, c);
        s.failed++;
    }

    private static void authFailure(Context ctx, Store.Cred c, String message, Summary s) {
        String msg = messageFor(message, "登录已过期，请重新连接");
        if (!Store.hasRecordForToday(ctx, c, Store.STATUS_FAIL)) {
            Store.Record r = new Store.Record();
            r.t = System.currentTimeMillis();
            r.date = Store.today();
            r.status = Store.STATUS_FAIL;
            r.message = msg;
            r.balance = c.balance;
            r.source = "auth";
            r.accountId = c.id;
            r.accountName = c.displayName();
            Store.addRecord(ctx, r);
        }
        Store.setAuthExpired(ctx, c, true);
        c.lastError = msg;
        Store.setFinalFailure(ctx, c, System.currentTimeMillis());
        Store.persist(ctx, c);
        s.expired++;
    }

    /** Manual "refresh credit" action across every account. */
    public static synchronized void refreshBalance(Context ctx) {
        List<Store.Cred> list = Store.accounts(ctx);
        for (Store.Cred c : list) {
            if (c.authExpired) continue;
            try {
                double b = WorkBuddy.credits(ctx, c);
                Store.setBalance(ctx, c, b, System.currentTimeMillis());
                c.lastError = "";
                Store.persist(ctx, c);
            } catch (WorkBuddy.AuthException e) {
                authFailure(ctx, c, messageFor(e.getMessage(), "登录已过期，请重新连接"), new Summary());
            } catch (Exception e) {
                String msg = e.getMessage();
                if (msg == null || msg.trim().isEmpty()) msg = "网络异常";
                c.lastError = "刷新积分失败：" + msg;
                Store.persist(ctx, c);
            }
        }
        Notifier.update(ctx);
        broadcast(ctx);
    }

    /**
     * Called on app open and service start. When the phone was off at midnight
     * or a previous attempt failed, this quietly catches up. Accounts that are
     * done, expired or finally failed for today are skipped inside the pass.
     */
    public static synchronized void catchUpIfNeeded(Context ctx) {
        if (Store.accounts(ctx).isEmpty()) return;
        if (!Store.anyAccountPending(ctx)) return;
        long now = System.currentTimeMillis();
        if (now - Store.lastAttemptAt(ctx) < 60_000L) return;
        runScheduledCheckin(ctx, "catchup");
    }

    private static String messageFor(String msg, String fallback) {
        if (msg == null) return fallback;
        String m = msg.trim();
        if (m.isEmpty()) return fallback;
        String low = m.toLowerCase(Locale.ROOT);
        if (low.equals("ok") || low.equals("success") || low.equals("success.")) return fallback;
        if (m.length() > 160) m = m.substring(0, 158) + "…";
        return m;
    }

    private static String friendlyMessage(String status, String msg) {
        if (Store.STATUS_ALREADY.equals(status)) {
            return "今日已签到（服务端已有记录）";
        }
        String m = messageFor(msg, "签到成功");
        if (m.equals("签到失败")) return "签到成功";
        return m;
    }

    private static String clean(String s) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() > 120 ? t.substring(0, 118) + "…" : t;
    }

    public static void broadcast(Context ctx) {
        try {
            Intent i = new Intent(ACTION_UPDATED);
            i.setPackage(ctx.getPackageName());
            ctx.sendBroadcast(i);
        } catch (Exception ignored) {
        }
    }
}
