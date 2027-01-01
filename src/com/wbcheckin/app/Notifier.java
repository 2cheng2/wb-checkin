package com.wbcheckin.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;

import java.util.List;

/**
 * One low-importance, silent, ongoing notification. With multiple accounts it
 * summarizes "done X / total Y" in the collapsed line and lists every account's
 * status when expanded. Updated only when state actually changes.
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
        List<Store.Cred> accounts = Store.accounts(ctx);
        String text;
        String big;
        if (accounts.isEmpty()) {
            text = "尚未连接账号 · 点按登录";
            big = "尚未连接 WorkBuddy 账号\n点按打开应用，用浏览器完成一次授权\n支持添加多个账号同时签到";
        } else if (Store.allAuthExpired(ctx)) {
            text = "登录已过期 · 点按重新连接";
            big = "全部账号的 WorkBuddy 登录已过期，自动签到已暂停\n点按打开应用重新连接";
        } else {
            int total = accounts.size();
            int done = 0;
            int retrying = 0;
            for (Store.Cred c : accounts) {
                if (c.hasSuccessToday()) done++;
                else if (c.retry > 0) retrying++;
            }
            StringBuilder lines = new StringBuilder();
            for (Store.Cred c : accounts) {
                String bal = c.balance >= 0 ? "余额 " + Store.formatBalance(c.balance) : "余额待刷新";
                if (lines.length() > 0) lines.append('\n');
                lines.append("· ").append(c.displayName())
                        .append("（").append(c.regionLabel()).append("）")
                        .append("：").append(c.todayStatusLabel())
                        .append(" · ").append(bal);
                if (c.authExpired) lines.append(" · 需重新登录");
            }
            Store.Cred active = Store.cred(ctx);
            String activeBal = active != null && active.balance >= 0
                    ? Store.formatBalance(active.balance) + " 积分" : "积分待刷新";

            if (done >= total) {
                text = "今日已签 " + done + "/" + total + " · " + activeBal;
                big = "今日 " + total + " 个账号全部签到完成\n" + lines
                        + "\n下次自动签到：明天 00:00";
            } else if (retrying > 0) {
                text = "签到重试中 · 已签 " + done + "/" + total + " · " + activeBal;
                big = "部分账号零点签到未完成，正在低功耗重试\n" + lines
                        + "\n每个失败账号最多重试 2 次";
            } else {
                text = "已签 " + done + "/" + total + " · 下次自动签到 00:00";
                big = "多账号模式 · 每天零点依次为每个账号签到\n" + lines
                        + "\n每天一次闹钟 · 无常驻轮询";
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
                .setSubText("低功耗 · 多账号");
        if (!accounts.isEmpty() && !Store.allAuthExpired(ctx)) {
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
