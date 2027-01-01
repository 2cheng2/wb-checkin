package com.wbcheckin.app;

import java.util.ArrayList;
import java.util.List;

/** Plain snapshot handed to the custom blueprint view. */
public final class UiState {

    /** One row in the account chips / accounts page. */
    public static final class AccountUi {
        public String id = "";
        public String label = "";
        public String regionLabel = "";
        public String statusLabel = "";
        public boolean statusFailed = false;
        public String balanceText = "";
        public boolean active = false;
        public boolean expired = false;
    }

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

    // Multi-account
    public List<AccountUi> accounts = new ArrayList<>();
    public int doneCount = 0;
    public int totalCount = 0;
    public String pendingDeleteId = "";
}
