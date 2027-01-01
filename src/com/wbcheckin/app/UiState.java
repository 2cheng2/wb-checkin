package com.wbcheckin.app;

import java.util.ArrayList;
import java.util.List;

/** Plain snapshot handed to the custom blueprint view. */
public final class UiState {
    public boolean loggedIn;
    public boolean loggingIn;
    public boolean authExpired;
    public String pendingRealmLabel = "";
    public String nickname = "";
    public String regionLabel = "";
    public double balance = -1.0;
    public long balanceAt = 0L;
    public boolean todayChecked;
    public long lastCheckinTime = 0L;
    public String lastCheckinStatus = "";
    public String lastRecordLine = "";
    public boolean lastRecordFailed = false;
    public int retryCount = 0;
    public String lastError = "";
    public long nextAlarmAt = 0L;
    public boolean exactOk = false;
    public boolean batteryOk = false;
    public boolean notifOk = false;
    public boolean busyRefresh = false;
    public String error = "";
    public List<Store.Record> history = new ArrayList<>();
}
