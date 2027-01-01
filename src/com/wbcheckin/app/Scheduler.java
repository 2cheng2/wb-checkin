package com.wbcheckin.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/**
 * One-shot alarm scheduling. There is deliberately no periodic polling and no
 * long-lived timer: exactly one RTC_WAKEUP alarm at the next local midnight
 * (plus rare retries after a failed attempt).
 */
public final class Scheduler {

    private static final int REQUEST_CODE = 7301;
    private static final long MIDNIGHT_GRACE_MS = 3_000L;

    private Scheduler() {
    }

    public static long nextMidnight(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_YEAR, 1);
        return c.getTimeInMillis() + MIDNIGHT_GRACE_MS;
    }

    public static boolean canScheduleExact(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        return am != null && am.canScheduleExactAlarms();
    }

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, CheckinReceiver.class);
        i.setAction(CheckinReceiver.ACTION_ALARM);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, REQUEST_CODE, i, flags);
    }

    private static void setAllowIdle(Context ctx, long triggerAt, boolean exact) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = alarmIntent(ctx);
        try {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        } catch (SecurityException e) {
            // Exact-alarm access can be revoked at any moment; fall back to an
            // inexact idle alarm instead of crashing or skipping the day.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        }
    }

    /** Schedules the next midnight check-in, replacing any older alarm. */
    public static void schedule(Context ctx) {
        if (Store.cred(ctx) == null) {
            cancel(ctx);
            return;
        }
        long at = nextMidnight(System.currentTimeMillis());
        Store.setNextAlarmAt(ctx, at);
        setAllowIdle(ctx, at, canScheduleExact(ctx));
    }

    /** Retry n (1..2) at +3 min / +10 min; the third failure becomes final. */
    public static void scheduleRetry(Context ctx, int retry) {
        long delay = retry <= 1 ? 3 * 60_000L : retry == 2 ? 10 * 60_000L : 30 * 60_000L;
        setAllowIdle(ctx, System.currentTimeMillis() + delay, canScheduleExact(ctx));
    }

    public static void cancel(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(alarmIntent(ctx));
        Store.setNextAlarmAt(ctx, 0L);
    }
}
