package com.wbcheckin.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;

/**
 * Receives the single daily alarm and a few system broadcasts. Network work
 * runs through goAsync() with a short PARTIAL_WAKE_LOCK so it can finish while
 * the screen is off; the wakelock is never held while idle.
 */
public final class CheckinReceiver extends BroadcastReceiver {

    public static final String ACTION_ALARM = "com.wbcheckin.app.ACTION_MIDNIGHT";

    @Override
    public void onReceive(final Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) return;
        final Context app = context.getApplicationContext();

        if (ACTION_ALARM.equals(action)) {
            runAsync(app, "alarm");
            return;
        }
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            if (Store.cred(app) == null) return;
            Scheduler.schedule(app);
            try {
                AgentService.start(app, AgentService.ACTION_START);
            } catch (Exception ignored) {
                // FGS launch from boot is best-effort; the alarm and sticky
                // service still cover the actual check-in.
            }
            if (!Store.hasSuccessToday(app)) runAsync(app, "boot");
            return;
        }
        if (Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action)) {
            if (Store.cred(app) != null) Scheduler.schedule(app);
        }
    }

    private void runAsync(final Context app, final String source) {
        if (Store.cred(app) == null) return;
        final PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock lock = pm == null ? null
                : pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wbcheckin:checkin");
        if (lock != null) {
            lock.setReferenceCounted(false);
            lock.acquire(120_000L);
        }
        final PendingResult pending = goAsync();
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Engine.runScheduledCheckin(app, source);
                } catch (Throwable ignored) {
                } finally {
                    if (lock != null && lock.isHeld()) lock.release();
                    pending.finish();
                }
            }
        }, "wb-checkin");
        t.start();
    }
}
