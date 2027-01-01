package com.wbcheckin.app;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service that only owns the silent ongoing notification. It has no
 * polling loop and holds no wakelock; all scheduled work is done by the
 * midnight alarm receiver. START_STICKY lets the system keep the process limbo
 * cheap and the notification available for reopening the hidden UI.
 */
public final class AgentService extends Service {

    public static final String ACTION_START = "com.wbcheckin.app.ACTION_START";
    public static final String ACTION_REFRESH = "com.wbcheckin.app.ACTION_REFRESH";
    public static final String ACTION_NOTIFY = "com.wbcheckin.app.ACTION_NOTIFY";

    private ExecutorService executor;

    public static boolean start(Context ctx, String action) {
        try {
            Intent i = new Intent(ctx, AgentService.class).setAction(action);
            ctx.startForegroundService(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Notifier.ensureChannel(this);
        executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "wb-agent");
            t.setDaemon(true);
            return t;
        });
    }

    private void foreground() {
        Notifier.ensureChannel(this);
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notifier.NOTIF_ID, Notifier.build(this),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(Notifier.NOTIF_ID, Notifier.build(this));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        foreground();
        final String action = intent == null ? ACTION_NOTIFY : intent.getAction();
        if (ACTION_START.equals(action)) {
            executor.execute(() -> {
                if (!Store.hasAccounts(this)) {
                    Notifier.update(this);
                    Engine.broadcast(this);
                } else if (Store.allAuthExpired(this)) {
                    Scheduler.cancel(this);
                    Notifier.update(this);
                    Engine.broadcast(this);
                } else {
                    Scheduler.schedule(this);
                    if (Store.anyAccountPending(this)) {
                        Engine.catchUpIfNeeded(this);
                    } else if (Store.balance(this) < 0) {
                        Engine.refreshBalance(this);
                    } else {
                        Notifier.update(this);
                        Engine.broadcast(this);
                    }
                }
            });
        } else if (ACTION_REFRESH.equals(action)) {
            executor.execute(() -> {
                if (!Store.hasAccounts(this)) {
                    Notifier.update(this);
                    Engine.broadcast(this);
                } else {
                    Engine.refreshBalance(this);
                }
            });
        } else {
            executor.execute(() -> Notifier.update(this));
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
