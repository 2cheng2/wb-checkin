package com.wbcheckin.app;

import android.content.Context;
import android.content.Intent;

import java.util.Locale;

/**
 * The small state machine around check-in and balance. All network work is
 * serialized; the only background work is the midnight alarm or an explicit
 * user refresh. No timers, no polling, no long-lived connections.
 */
public final class Engine {

    public static final String ACTION_UPDATED = "com.wbcheckin.app.ACTION_UPDATED";
    public static final int RESULT_SKIP = 0;
    public static final int RESULT_SUCCESS = 1;
    public static final int RESULT_RETRY = 2;
    public static final int RESULT_FAIL = 3;
    public static final int RESULT_AUTH = 4;
    public static final int RESULT_NO_CRED = 5;

    private Engine() {
    }

    /** Called by the alarm receiver, service startup and catch-up. */
    public static synchronized int runScheduledCheckin(Context ctx, String source) {
        int result = doRunScheduled(ctx, source);
        Notifier.update(ctx);
        broadcast(ctx);
        return result;
    }

    private static int doRunScheduled(Context ctx, String source) {
        Store.Cred c = Store.cred(ctx);
        if (c == null) return RESULT_NO_CRED;
        if (Store.hasSuccessToday(ctx)) {
            Store.setRetryCount(ctx, 0);
            Scheduler.schedule(ctx);
            return RESULT_SKIP;
        }
        if (Store.authExpired(ctx)) {
            Scheduler.cancel(ctx);
            return RESULT_AUTH;
        }
        long now = System.currentTimeMillis();
        if (("service".equals(source) || "boot".equals(source) || "catchup".equals(source))
                && now - Store.lastAttemptAt(ctx) < 15_000L) {
            return RESULT_SKIP;
        }
        Store.setLastAttemptAt(ctx, now);

        try {
            WorkBuddy.CheckinOutcome outcome = WorkBuddy.checkin(ctx, c);
            if (outcome.ok || outcome.already) {
                String status = outcome.ok ? Store.STATUS_OK : Store.STATUS_ALREADY;
                String message = friendlyMessage(status, outcome.message);
                double balance = Store.balance(ctx);
                String balanceError = "";
                try {
                    balance = WorkBuddy.credits(ctx, c);
                    Store.setBalance(ctx, balance, System.currentTimeMillis());
                } catch (Exception e) {
                    balanceError = e.getMessage() == null ? "未知错误" : e.getMessage();
                }
                long t = System.currentTimeMillis();
                if (!Store.hasRecordForToday(ctx, status)) {
                    Store.Record r = new Store.Record();
                    r.t = t;
                    r.date = Store.today();
                    r.status = status;
                    r.message = message;
                    r.balance = balance;
                    r.source = source;
                    Store.addRecord(ctx, r);
                }
                Store.markCheckin(ctx, status, t);
                Store.setLastError(ctx, balanceError.isEmpty() ? "" : "已签到，但积分刷新失败：" + clean(balanceError));
                Scheduler.schedule(ctx);
                return RESULT_SUCCESS;
            }
            return failure(ctx, messageFor(outcome.message, "签到失败"), source);
        } catch (WorkBuddy.AuthException e) {
            return authFailure(ctx, messageFor(e.getMessage(), "登录已过期，请重新连接"));
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg == null || msg.trim().isEmpty()) msg = "网络异常";
            return failure(ctx, msg, source);
        }
    }

    private static int failure(Context ctx, String message, String source) {
        long now = System.currentTimeMillis();
        String msg = messageFor(message, "签到失败");
        Store.setLastError(ctx, msg);
        int retry = Store.retryCount(ctx) + 1;
        if (retry < 3) {
            Store.setRetryCount(ctx, retry);
            Scheduler.scheduleRetry(ctx, retry);
            Store.setLastError(ctx, "未完成，稍后自动重试（" + retry + "/2）· " + msg);
            return RESULT_RETRY;
        }
        if (!Store.hasRecordForToday(ctx, Store.STATUS_FAIL)) {
            Store.Record r = new Store.Record();
            r.t = now;
            r.date = Store.today();
            r.status = Store.STATUS_FAIL;
            r.message = msg;
            r.balance = Store.balance(ctx);
            r.source = source;
            Store.addRecord(ctx, r);
        }
        Store.setFinalFailure(ctx, now);
        Store.setLastError(ctx, msg);
        Scheduler.schedule(ctx);
        return RESULT_FAIL;
    }

    private static int authFailure(Context ctx, String message) {
        String msg = messageFor(message, "登录已过期，请重新连接");
        Store.setAuthExpired(ctx, true);
        Store.setLastError(ctx, msg);
        Store.setRetryCount(ctx, 0);
        if (!Store.hasRecordForToday(ctx, Store.STATUS_FAIL)) {
            Store.Record r = new Store.Record();
            r.t = System.currentTimeMillis();
            r.date = Store.today();
            r.status = Store.STATUS_FAIL;
            r.message = msg;
            r.balance = Store.balance(ctx);
            r.source = "auth";
            Store.addRecord(ctx, r);
        }
        Store.setFinalFailure(ctx, System.currentTimeMillis());
        Scheduler.cancel(ctx);
        return RESULT_AUTH;
    }

    /** Manual "refresh credit" action; does not attempt a check-in. */
    public static synchronized void refreshBalance(Context ctx) {
        Store.Cred c = Store.cred(ctx);
        if (c == null) {
            Notifier.update(ctx);
            broadcast(ctx);
            return;
        }
        try {
            double b = WorkBuddy.credits(ctx, c);
            Store.setBalance(ctx, b, System.currentTimeMillis());
            Store.setLastError(ctx, "");
        } catch (WorkBuddy.AuthException e) {
            Store.setAuthExpired(ctx, true);
            Store.setLastError(ctx, messageFor(e.getMessage(), "登录已过期，请重新连接"));
            Scheduler.cancel(ctx);
        } catch (Exception e) {
            String msg = e.getMessage();
            if (msg == null || msg.trim().isEmpty()) msg = "网络异常";
            Store.setLastError(ctx, "刷新积分失败：" + msg);
        }
        Notifier.update(ctx);
        broadcast(ctx);
    }

    /**
     * Called on app open and service start. When the phone was off at midnight
     * or a previous attempt failed, this quietly catches up today's check-in.
     * A failed day is never retried in an endless loop.
     */
    public static synchronized void catchUpIfNeeded(Context ctx) {
        Store.Cred c = Store.cred(ctx);
        if (c == null || Store.authExpired(ctx)) return;
        if (Store.hasSuccessToday(ctx)) return;
        if (Store.today().equals(Store.lastFailDate(ctx))) return;
        long now = System.currentTimeMillis();
        if (Store.retryCount(ctx) > 0) {
            if (now - Store.lastAttemptAt(ctx) < 60_000L) return;
        } else {
            if (now - Store.lastAttemptAt(ctx) < 15_000L) return;
        }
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
