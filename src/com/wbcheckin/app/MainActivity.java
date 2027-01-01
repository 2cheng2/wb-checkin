package com.wbcheckin.app;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The only Activity. It stays tiny: custom view, browser OAuth polling, service
 * control and system-permission intents. It is excluded from recents so once
 * backgrounded the persistent notification is the way back in.
 */
public final class MainActivity extends Activity implements BlueprintView.Listener {

    private static final int REQ_NOTIFICATIONS = 9102;
    private static final long LOGIN_TIMEOUT_MS = 10 * 60_000L;

    private BlueprintView view;
    private Handler ui;
    private ExecutorService netExec;
    private BroadcastReceiver updatedReceiver;
    private boolean receiverRegistered = false;

    private boolean historyOpen = false;
    private boolean accountsOpen = false;
    private boolean loggingIn = false;
    private boolean pollInFlight = false;
    private boolean refreshing = false;
    private boolean resumed = false;
    private boolean notifRequestInFlight = false;
    private boolean awaitingExact = false;
    private boolean awaitingBattery = false;
    private String pollState = "";
    private WorkBuddy.Realm pollRealm = WorkBuddy.Realm.CN;
    private long pollDeadline = 0L;
    private String transientError = "";
    private int refreshSeq = 0;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            doPoll();
        }
    };

    private final Runnable refreshTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (refreshing) {
                refreshing = false;
                transientError = "刷新超时，请稍后重试";
                syncUi();
            }
        }
    };

    private final Runnable countdownRunnable = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            view.invalidate();
            ui.postDelayed(this, 60_000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Notifier.ensureChannel(this);
        ui = new Handler(Looper.getMainLooper());
        netExec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "wb-net");
            t.setDaemon(true);
            return t;
        });
        view = new BlueprintView(this, this);
        setContentView(view);

        updatedReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                refreshing = false;
                ui.removeCallbacks(refreshTimeoutRunnable);
                transientError = "";
                syncUi();
            }
        };
        IntentFilter filter = new IntentFilter(Engine.ACTION_UPDATED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(updatedReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(updatedReceiver, filter);
        }
        receiverRegistered = true;

        resumePendingIfNeeded();
        syncUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        if (awaitingExact) awaitingExact = false;
        if (awaitingBattery) awaitingBattery = false;
        if (Store.cred(this) != null && !Store.authExpired(this)) {
            if (!historyOpen) AgentService.start(this, AgentService.ACTION_START);
            if (Scheduler.canScheduleExact(this)) Scheduler.schedule(this);
            if (!loggingIn) resumePendingIfNeeded();
        } else if (!loggingIn) {
            resumePendingIfNeeded();
        }
        syncUi();
        if (!historyOpen) maybePermissionFlow();
    }

    @Override
    protected void onPause() {
        resumed = false;
        ui.removeCallbacks(countdownRunnable);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean loggedIn = Store.cred(this) != null && !Store.authExpired(this);
        boolean loginOrPermissionFlow = loggingIn || notifRequestInFlight
                || awaitingExact || awaitingBattery
                || !Store.pendingState(this).isEmpty();
        if (loggedIn && !loginOrPermissionFlow && !isChangingConfigurations()) {
            // "Hidden" background UI: the service + notification remain, the
            // Activity (and its custom view) is recreated on notification tap.
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (receiverRegistered) {
            try {
                unregisterReceiver(updatedReceiver);
            } catch (Exception ignored) {
            }
            receiverRegistered = false;
        }
        if (netExec != null) netExec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (accountsOpen) {
            onBack();
        } else if (historyOpen) {
            onBack();
        } else if (view.getPage() == BlueprintView.PAGE_LOGIN && Store.hasAccounts(this) && !loggingIn) {
            onBack();
        } else if (loggingIn) {
            onCancelLogin();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        syncUi();
    }

    // ------------------------------------------------------------------ UI sync

    private void syncUi() {
        UiState s = new UiState();
        Store.Cred c = Store.cred(this);
        s.authExpired = Store.authExpired(this);
        s.loggedIn = c != null && !s.authExpired;
        s.loggingIn = loggingIn;
        s.pendingRealmLabel = loggingIn && pollRealm != null ? pollRealm.label : "";
        if (c != null) {
            s.nickname = c.displayName();
            s.regionLabel = c.regionLabel();
        }
        s.balance = c == null ? -1.0 : c.balance;
        s.balanceAt = c == null ? 0L : c.balanceAt;
        s.todayChecked = c != null && c.hasSuccessToday();
        s.lastCheckinTime = c == null ? 0L : c.lastTime;
        s.lastCheckinStatus = c == null ? "" : c.lastStatus;
        s.retryCount = c == null ? 0 : c.retry;
        s.lastError = c == null ? "" : c.lastError;
        s.nextAlarmAt = Store.nextAlarmAt(this);
        if (s.loggedIn && s.nextAlarmAt <= 0L) {
            s.nextAlarmAt = Scheduler.nextMidnight(System.currentTimeMillis());
        }
        Store.Record last = Store.lastRecord(this);
        if (last != null) {
            s.lastRecordLine = "LAST · " + Store.stamp(last.t) + " · " + last.statusLabel();
            s.lastRecordFailed = !last.ok();
        } else {
            s.lastRecordLine = "LAST · 暂无记录";
            s.lastRecordFailed = false;
        }
        s.exactOk = Scheduler.canScheduleExact(this);
        s.batteryOk = isBatteryIgnored();
        s.notifOk = notificationsGranted();
        s.busyRefresh = refreshing;
        s.error = transientError == null ? "" : transientError;
        s.history = Store.history(this);
        s.accounts.clear();
        int done = 0;
        for (Store.Cred acc : Store.accounts(this)) {
            UiState.AccountUi a = new UiState.AccountUi();
            a.id = acc.id;
            a.label = acc.displayName();
            a.regionLabel = acc.regionLabel();
            a.statusLabel = acc.todayStatusLabel();
            a.statusFailed = acc.authExpired || acc.finallyFailedToday();
            a.balanceText = acc.balance >= 0
                    ? "余额 " + Store.formatBalance(acc.balance) + " 积分" : "余额未刷新";
            a.expired = acc.authExpired;
            a.active = acc.id.equals(Store.activeId(this));
            s.accounts.add(a);
            if (acc.hasSuccessToday()) done++;
        }
        s.totalCount = s.accounts.size();
        s.doneCount = done;
        view.setState(s);
        if (resumed && !historyOpen) {
            ui.removeCallbacks(countdownRunnable);
            ui.postDelayed(countdownRunnable, 60_000L);
        }
    }

    private boolean notificationsGranted() {
        if (!Notifier.notificationsEnabled(this)) return false;
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private boolean isBatteryIgnored() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    // ------------------------------------------------------------------ actions

    @Override
    public void onLogin(boolean global) {
        if (loggingIn) return;
        loggingIn = true;
        transientError = "";
        historyOpen = false;
        accountsOpen = false;
        view.setPage(BlueprintView.PAGE_LOGIN);
        final WorkBuddy.Realm realm = global ? WorkBuddy.Realm.GLOBAL : WorkBuddy.Realm.CN;
        pollRealm = realm;
        syncUi();
        netExec.execute(() -> {
            try {
                final WorkBuddy.Session session = WorkBuddy.startLogin(realm);
                ui.post(() -> {
                    if (!loggingIn) return;
                    pollState = session.state;
                    pollDeadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS;
                    Store.setPendingLogin(this, session.state, realm.region, pollDeadline);
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(session.authUrl)));
                    } catch (Exception e) {
                        failLogin("没有可用浏览器，请安装浏览器后重试");
                        return;
                    }
                    syncUi();
                    schedulePoll(1_500L);
                });
            } catch (final Exception e) {
                ui.post(() -> failLogin(messageOf(e, "发起登录失败")));
            }
        });
    }

    @Override
    public void onCancelLogin() {
        if (loggingIn) failLogin("已取消授权");
    }

    private void failLogin(String message) {
        loggingIn = false;
        pollInFlight = false;
        pollState = "";
        pollDeadline = 0L;
        ui.removeCallbacks(pollRunnable);
        Store.clearPendingLogin(this);
        transientError = message == null ? "授权失败" : message;
        syncUi();
    }

    private void finishLogin(Store.Cred cred) {
        loggingIn = false;
        pollInFlight = false;
        pollState = "";
        pollDeadline = 0L;
        ui.removeCallbacks(pollRunnable);
        Store.login(this, cred);
        transientError = "";
        refreshing = false;
        ui.removeCallbacks(refreshTimeoutRunnable);
        accountsOpen = false;
        historyOpen = false;
        view.setPage(BlueprintView.PAGE_DASH);
        AgentService.start(this, AgentService.ACTION_START);
        syncUi();
        if (resumed) maybePermissionFlow();
    }

    private void resumePendingIfNeeded() {
        String pending = Store.pendingState(this);
        if (Store.cred(this) != null && !Store.authExpired(this)) {
            if (!pending.isEmpty()) Store.clearPendingLogin(this);
            return;
        }
        if (loggingIn || pending == null || pending.isEmpty()) return;
        long deadline = Store.pendingDeadline(this);
        if (deadline <= System.currentTimeMillis()) {
            Store.clearPendingLogin(this);
            transientError = "授权已超时，请重新点击登录";
            return;
        }
        pollState = pending;
        pollRealm = WorkBuddy.Realm.fromRegion(Store.pendingRealm(this));
        pollDeadline = deadline;
        loggingIn = true;
        schedulePoll(600L);
    }

    private void schedulePoll(long delayMs) {
        ui.removeCallbacks(pollRunnable);
        ui.postDelayed(pollRunnable, delayMs);
    }

    private void doPoll() {
        if (!loggingIn || pollInFlight) return;
        if (System.currentTimeMillis() > pollDeadline) {
            failLogin("授权超时，请重新点击登录");
            return;
        }
        if (pollState == null || pollState.isEmpty()) return;
        pollInFlight = true;
        final String state = pollState;
        final WorkBuddy.Realm realm = pollRealm;
        netExec.execute(() -> {
            final WorkBuddy.Poll result = WorkBuddy.pollLogin(state, realm);
            ui.post(() -> onPollResult(result));
        });
    }

    private void onPollResult(WorkBuddy.Poll result) {
        pollInFlight = false;
        if (!loggingIn) return;
        if (result.status == WorkBuddy.Poll.DONE && result.cred != null) {
            finishLogin(result.cred);
        } else if (result.status == WorkBuddy.Poll.FAILED) {
            failLogin(result.message);
        } else {
            schedulePoll(2_000L);
        }
    }

    @Override
    public void onRefresh() {
        if (refreshing) return;
        if (Store.cred(this) == null) return;
        refreshing = true;
        transientError = "";
        refreshSeq++;
        ui.removeCallbacks(refreshTimeoutRunnable);
        ui.postDelayed(refreshTimeoutRunnable, 35_000L);
        syncUi();
        boolean started = AgentService.start(this, AgentService.ACTION_REFRESH);
        if (!started) {
            refreshing = false;
            transientError = "无法启动后台刷新";
            ui.removeCallbacks(refreshTimeoutRunnable);
            syncUi();
        }
    }

    @Override
    public void onOpenHistory() {
        historyOpen = true;
        accountsOpen = false;
        view.setPage(BlueprintView.PAGE_HISTORY);
        syncUi();
    }

    @Override
    public void onOpenAccounts() {
        accountsOpen = true;
        historyOpen = false;
        view.setPage(BlueprintView.PAGE_ACCOUNTS);
        syncUi();
    }

    @Override
    public void onSelectAccount(String id) {
        Store.setActive(this, id);
        transientError = "";
        syncUi();
        Notifier.update(this);
    }

    @Override
    public void onAddAccount() {
        accountsOpen = false;
        historyOpen = false;
        loggingIn = false;
        transientError = "";
        view.setPage(BlueprintView.PAGE_LOGIN);
        syncUi();
    }

    @Override
    public void onDeleteAccount(String id) {
        Store.deleteAccount(this, id);
        if (!Store.hasAccounts(this)) {
            accountsOpen = false;
            view.setPage(BlueprintView.PAGE_LOGIN);
        }
        Scheduler.schedule(this);
        syncUi();
        Notifier.update(this);
    }

    @Override
    public void onBack() {
        historyOpen = false;
        accountsOpen = false;
        view.setPage(BlueprintView.PAGE_DASH);
        syncUi();
    }

    @Override
    public void onExactAlarm() {
        openExactAlarmSettings();
    }

    @Override
    public void onBattery() {
        openBatterySettings();
    }

    // ------------------------------------------------------------------ permission onboarding

    private void maybePermissionFlow() {
        if (historyOpen) return;
        if (Store.cred(this) == null || Store.authExpired(this)) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !Store.notifAsked(this) && !notifRequestInFlight) {
            Store.setNotifAsked(this, true);
            notifRequestInFlight = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
            return;
        }
        if (Build.VERSION.SDK_INT >= 31 && !Scheduler.canScheduleExact(this)) {
            if (!Store.permPrompted(this)) {
                Store.setPermPrompted(this, true);
                awaitingExact = true;
                openExactAlarmSettings();
            }
            return;
        }
        if (!isBatteryIgnored() && !Store.batteryPrompted(this)) {
            Store.setBatteryPrompted(this, true);
            awaitingBattery = true;
            openBatterySettings();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            notifRequestInFlight = false;
            Notifier.update(this);
            syncUi();
            maybePermissionFlow();
        }
    }

    private void openExactAlarmSettings() {
        awaitingExact = true;
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            openAppDetails();
        }
    }

    private void openAppDetails() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private void openBatterySettings() {
        awaitingBattery = true;
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                openAppDetails();
            }
        }
    }

    private static String messageOf(Exception e, String fallback) {
        String m = e == null ? null : e.getMessage();
        if (m == null) return fallback;
        String t = m.trim();
        if (t.isEmpty()) return fallback;
        return t.length() > 140 ? t.substring(0, 138) + "…" : t;
    }
}
