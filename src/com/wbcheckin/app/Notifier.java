package com.wbcheckin.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;

/**
 * One low-importance, silent, ongoing notification. It shows next check-in /
 * today's result / balance and offers a manual refresh action. No notification
 * is posted periodically; it is updated only when state actually changes.
 */
public final class Notifier {

    public static final String CHANNEL_ID = "wb_agent";
    public static final int NOTIF_ID = 1001;

    private Notifier() {
    }

    public static void ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "自动签到状态", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("常驻显示下次签到、积分与签到结果");
        ch.setShowBadge(false);
        ch.enableLights(false);
        ch.enableVibration(false);
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
    }

    public static boolean notificationsEnabled(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm != null && nm.areNotificationsEnabled();
    }

    private static PendingIntent openIntent(Context ctx) {
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(ctx, 1, open, flags);
    }

    public static Notification build(Context ctx) {
        Store.Cred cred = Store.cred(ctx);
        boolean expired = Store.authExpired(ctx);
        String text;
        String big;
        if (cred == null) {
            text = "尚未连接账号 · 点按登录";
            big = "尚未连接 WorkBuddy 账号\n点按打开应用，用浏览器完成一次授权";
        } else if (expired) {
            text = "登录已过期 · 点按重新连接";
            big = "WorkBuddy 登录已过期，自动签到已暂停\n点按打开应用重新连接";
        } else {
            String balance = Store.balance(ctx) >= 0
                    ? "余额 " + Store.formatBalance(Store.balance(ctx)) + " 积分"
                    : "积分待刷新";
            if (Store.hasSuccessToday(ctx)) {
                text = "今日已签 " + Store.clock(Store.lastCheckinTime(ctx)) + " · " + balance;
                big = "今日已签到 " + Store.clock(Store.lastCheckinTime(ctx)) + " · " + balance
                        + "\n下次自动签到：明天 00:00";
            } else if (Store.retryCount(ctx) > 0) {
                text = "签到重试中（" + Store.retryCount(ctx) + "/2）· " + balance;
                big = "零点签到未完成，正在低功耗重试 · " + balance
                        + "\n每天最多 1 次主闹钟 + 2 次重试";
            } else {
                text = "下次自动签到 00:00 · " + balance;
                big = "下次自动签到：今天 00:00（熄屏也会唤醒）\n"
                        + "每天一次闹钟 · 无常驻轮询 · " + balance;
            }
        }
        Notification.Builder b = new Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("WorkBuddy 自动签到")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(big))
                .setContentIntent(openIntent(ctx))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setSubText("低功耗 · 每日一次");
        if (cred != null && !expired) {
            Intent refresh = new Intent(ctx, AgentService.class).setAction(AgentService.ACTION_REFRESH);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getForegroundService(ctx, 2, refresh, flags);
            b.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(ctx, R.drawable.ic_notify), "刷新积分", pi).build());
        }
        return b.build();
    }

    public static void update(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannel(ctx);
        try {
            nm.notify(NOTIF_ID, build(ctx));
        } catch (Exception ignored) {
        }
    }
}
