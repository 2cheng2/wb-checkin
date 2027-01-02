package com.wbcheckin.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * The whole UI is one custom Canvas view: a black drafting-sheet blueprint
 * matching the DrawAI "engine primer" v2 style (dark page, white lines/grid,
 * mono annotations, one red stamp). No images, no layouts, no animation loops.
 */
public final class BlueprintView extends View {

    public interface Listener {
        void onLogin(boolean global);
        void onCancelLogin();
        void onRefresh();
        void onOpenHistory();
        void onBack();
        void onExactAlarm();
        void onBattery();
        void onOpenAccounts();
        void onSelectAccount(String id);
        void onAddAccount();
        void onDeleteAccount(String id);
    }

    private static final int C_BG = 0xFF07080B;
    private static final int C_SURFACE = 0xFF0F1216;
    private static final int C_FIELD = 0xFF181C22;
    private static final int C_TEXT = 0xFFF2F5F9;
    private static final int C_MUTED = 0xFF8E99A6;
    private static final int C_RED = 0xFFB23A2E;

    private final float density;
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface SERIF = Typeface.create("serif", Typeface.BOLD);
    private final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface SANS_BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    private final Typeface MONO = Typeface.MONOSPACE;
    private final Typeface MONO_BOLD = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);

    private final RectF rLoginCn = new RectF();
    private final RectF rLoginGlobal = new RectF();
    private final RectF rCancel = new RectF();
    private final RectF rRefresh = new RectF();
    private final RectF rHistory = new RectF();
    private final RectF rExact = new RectF();
    private final RectF rBattery = new RectF();
    private final RectF rBack = new RectF();
    private final RectF rTmp = new RectF();
    private final RectF rAccountsBtn = new RectF();
    private final RectF rAddAccount = new RectF();

    public static final int PAGE_DASH = 0;
    public static final int PAGE_HISTORY = 1;
    public static final int PAGE_ACCOUNTS = 2;
    public static final int PAGE_LOGIN = 3;

    private Listener listener;
    private UiState st = new UiState();
    private int page = PAGE_DASH;
    private int pressedId = 0;
    private final java.util.List<RectF> chipRects = new java.util.ArrayList<>();
    private final java.util.List<String> chipIds = new java.util.ArrayList<>();
    private final java.util.List<RectF> rowRects = new java.util.ArrayList<>();
    private final java.util.List<RectF> delRects = new java.util.ArrayList<>();
    private final java.util.List<String> rowIds = new java.util.ArrayList<>();
    private String pendingDeleteId = "";

    private float scrollY = 0f;
    private float maxScroll = 0f;
    private float downY = 0f;
    private float lastY = 0f;
    private boolean dragging = false;

    public BlueprintView(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        this.density = context.getResources().getDisplayMetrics().density;
        setBackgroundColor(C_BG);
        setFocusable(true);
        paintInit();
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setState(UiState s) {
        if (s != null) st = s;
        invalidate();
    }

    public void setPage(int p) {
        page = p;
        scrollY = 0f;
        pressedId = 0;
        dragging = false;
        chipIndexReset();
        pendingDeleteId = "";
        invalidate();
    }

    public int getPage() {
        return page;
    }

    /** v1.0 compatibility shim. */
    public void setHistoryMode(boolean on) {
        setPage(on ? PAGE_HISTORY : PAGE_DASH);
    }

    private void chipIndexReset() {
        chipRects.clear();
        chipIds.clear();
        rowRects.clear();
        delRects.clear();
        rowIds.clear();
    }

    private void paintInit() {
        tp.setAntiAlias(true);
        tp.setStyle(Paint.Style.FILL);
        sp.setAntiAlias(true);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeCap(Paint.Cap.BUTT);
        sp.setStrokeJoin(Paint.Join.MITER);
    }

    private float dp(float v) {
        return v * density;
    }

    private static int a(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    // ------------------------------------------------------------------ text helpers

    private void txt(Canvas c, String s, float x, float y, float size,
                     Typeface tf, int color, Paint.Align align, float letterSpacing) {
        tp.setTypeface(tf);
        tp.setTextSize(size * density);
        tp.setColor(color);
        tp.setTextAlign(align);
        tp.setLetterSpacing(letterSpacing);
        tp.setStyle(Paint.Style.FILL);
        c.drawText(s, x, y, tp);
        tp.setLetterSpacing(0f);
    }

    private float widthOf(String s, float size, Typeface tf, float letterSpacing) {
        tp.setTypeface(tf);
        tp.setTextSize(size * density);
        tp.setLetterSpacing(letterSpacing);
        float w = tp.measureText(s);
        tp.setLetterSpacing(0f);
        return w;
    }

    private String fit(String s, float size, Typeface tf, float letterSpacing, float maxWidth) {
        if (s == null) s = "";
        float w = widthOf(s, size, tf, letterSpacing);
        if (w <= maxWidth) return s;
        String ell = "…";
        int end = s.length();
        while (end > 1 && widthOf(s.substring(0, end) + ell, size, tf, letterSpacing) > maxWidth) {
            end--;
        }
        return s.substring(0, end) + ell;
    }

    private void txtFit(Canvas c, String s, float x, float y, float size,
                        Typeface tf, int color, Paint.Align align, float ls, float maxWidth) {
        String f = fit(s, size, tf, ls, maxWidth);
        txt(c, f, x, y, size, tf, color, align, ls);
    }

    private float drawFittedValue(Canvas c, String s, float x, float y, float startSize, float minSize,
                                  Typeface tf, int color, float maxWidth) {
        float size = startSize;
        while (size > minSize && widthOf(s, size, tf, 0f) > maxWidth) size -= 1.5f;
        tp.setTypeface(tf);
        tp.setTextSize(size * density);
        tp.setColor(color);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setLetterSpacing(0f);
        tp.setStyle(Paint.Style.FILL);
        c.drawText(s, x, y, tp);
        return tp.measureText(s);
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        drawGrid(canvas, w, h);
        drawFrame(canvas, w, h);
        if (page == PAGE_HISTORY) {
            drawHistory(canvas, w, h);
        } else if (page == PAGE_ACCOUNTS) {
            drawAccounts(canvas, w, h);
        } else if (page == PAGE_LOGIN) {
            drawLogin(canvas, w, h);
        } else if (st.loggedIn && !st.authExpired) {
            drawDashboard(canvas, w, h);
        } else {
            drawLogin(canvas, w, h);
        }
    }

    private void drawGrid(Canvas canvas, int w, int h) {
        float step = dp(24f);
        float major = dp(120f);
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_TEXT);
        sp.setStrokeWidth(dp(0.65f));
        int i = 0;
        for (float x = 0; x <= w; x += step, i++) {
            sp.setAlpha(i % 5 == 0 ? 24 : 9);
            canvas.drawLine(x, 0, x, h, sp);
        }
        i = 0;
        for (float y = 0; y <= h; y += step, i++) {
            sp.setAlpha(i % 5 == 0 ? 24 : 9);
            canvas.drawLine(0, y, w, y, sp);
        }
    }

    private void drawFrame(Canvas canvas, int w, int h) {
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_TEXT);
        sp.setAlpha(160);
        sp.setStrokeWidth(dp(1.1f));
        canvas.drawRect(dp(10f), dp(10f), w - dp(10f), h - dp(10f), sp);
        sp.setAlpha(70);
        sp.setStrokeWidth(dp(0.7f));
        canvas.drawRect(dp(16f), dp(16f), w - dp(16f), h - dp(16f), sp);

        // Registration crosshairs at the two quiet corners.
        sp.setAlpha(110);
        sp.setStrokeWidth(dp(0.8f));
        float m = dp(25f);
        canvas.drawLine(m - dp(4f), m, m + dp(4f), m, sp);
        canvas.drawLine(m, m - dp(4f), m, m + dp(4f), sp);
        float bx = w - dp(25f);
        float by = h - dp(25f);
        canvas.drawLine(bx - dp(4f), by, bx + dp(4f), by, sp);
        canvas.drawLine(bx, by - dp(4f), bx, by + dp(4f), sp);
    }

    private void drawHeader(Canvas canvas, int w, String title, String sub, boolean back) {
        float x0 = dp(26f);
        float x1 = w - dp(26f);
        txt(canvas, "WORKBUDDY / CHECK-IN", x0, dp(28f), 8.0f, MONO, C_MUTED, Paint.Align.LEFT, 0.12f);
        txt(canvas, "PLATE 01", x1, dp(28f), 8.0f, MONO, C_MUTED, Paint.Align.RIGHT, 0.12f);
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_TEXT);
        sp.setStrokeWidth(dp(0.8f));
        sp.setAlpha(65);
        canvas.drawLine(x0, dp(38f), x1, dp(38f), sp);

        txt(canvas, title, x0, dp(75f), 26.0f, SERIF, C_TEXT, Paint.Align.LEFT, 0.02f);
        txt(canvas, sub, x0, dp(92f), 8.0f, MONO, C_MUTED, Paint.Align.LEFT, 0.16f);

        sp.setColor(C_TEXT);
        sp.setAlpha(190);
        sp.setStrokeWidth(dp(1.1f));
        canvas.drawLine(x0, dp(102f), x1, dp(102f), sp);
        sp.setAlpha(80);
        sp.setStrokeWidth(dp(0.7f));
        canvas.drawLine(x0, dp(105f), x1, dp(105f), sp);

        if (back) {
            rBack.set(x1 - dp(78f), dp(51f), x1, dp(86f));
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(C_TEXT);
            sp.setAlpha(pressedId == 8 ? 36 : 10);
            canvas.drawRect(rBack, sp);
            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(C_TEXT);
            sp.setAlpha(200);
            sp.setStrokeWidth(dp(1.0f));
            canvas.drawRect(rBack, sp);
            txt(canvas, "← 返回", rBack.centerX(), rBack.centerY() + dp(3.6f), 10.0f,
                    SANS_BOLD, C_TEXT, Paint.Align.CENTER, 0.04f);
        } else {
            rBack.setEmpty();
        }
    }

    private void drawFooter(Canvas canvas, int w, int h) {
        txt(canvas, "1 ALARM / DAY  ·  NO POLLING  ·  LOW POWER", w / 2f, h - dp(18f),
                7.1f, MONO, C_MUTED, Paint.Align.CENTER, 0.07f);
    }

    private void clearHitRects() {
        rLoginCn.setEmpty();
        rLoginGlobal.setEmpty();
        rCancel.setEmpty();
        rRefresh.setEmpty();
        rHistory.setEmpty();
        rExact.setEmpty();
        rBattery.setEmpty();
        rAccountsBtn.setEmpty();
        rAddAccount.setEmpty();
    }

    private void computeBottom(int w, int h, RectF primary, RectF history, RectF[] outBadges) {
        float x0 = dp(26f);
        float x1 = w - dp(26f);
        float footer = h - dp(18f);
        float badgeH = dp(34f);
        float badgeTop = footer - dp(14f) - badgeH;
        float histBottom = badgeTop - dp(12f);
        float histTop = histBottom - dp(44f);
        float refreshBottom = histTop - dp(10f);
        float refreshTop = refreshBottom - dp(50f);
        primary.set(x0, refreshTop, x1, refreshBottom);
        history.set(x0, histTop, x1, histBottom);
        outBadges[0] = new RectF(x0, badgeTop, x0 + (x1 - x0 - dp(8f)) / 2f, badgeTop + badgeH);
        outBadges[1] = new RectF(x0 + (x1 - x0 - dp(8f)) / 2f + dp(8f), badgeTop, x1, badgeTop + badgeH);
    }

    private void drawDashboard(Canvas canvas, int w, int h) {
        clearHitRects();
        drawHeader(canvas, w, "零点自动签到", "WORKBUDDY · DAILY CHECK-IN", false);
        float x0 = dp(26f);
        float x1 = w - dp(26f);

        RectF primary = new RectF();
        RectF history = new RectF();
        RectF[] badges = new RectF[2];
        computeBottom(w, h, primary, history, badges);
        rRefresh.set(primary);
        rHistory.set(history);
        rExact.set(badges[0]);
        rBattery.set(badges[1]);

        drawAccountChips(canvas, w);
        float regionTop = dp(166f);
        float regionBottom = primary.top - dp(10f);
        float avail = regionBottom - regionTop;
        float R = Math.max(dp(30f), Math.min(dp(72f), (avail - dp(126f)) / 2f));
        float blockH = 2f * R + dp(126f);
        float y0 = regionTop + Math.max(0f, (avail - blockH) / 2f);
        float cx = w / 2f;
        float cy = y0 + R;
        drawDial(canvas, cx, cy, R);

        float labelY = y0 + 2f * R + dp(28f);
        float valueY = labelY + dp(54f);
        float statusY = valueY + dp(24f);
        float lastY = statusY + dp(20f);

        txt(canvas, "CURRENT CREDIT / 当前积分", x0, labelY, 8.2f, MONO, C_MUTED,
                Paint.Align.LEFT, 0.10f);
        if (st.balanceAt > 0) {
            txt(canvas, "SYNCED " + Store.timeOnly(st.balanceAt), x1, labelY, 8.0f, MONO, C_MUTED,
                    Paint.Align.RIGHT, 0.08f);
        } else {
            txt(canvas, "NOT SYNCED", x1, labelY, 8.0f, MONO, C_MUTED, Paint.Align.RIGHT, 0.08f);
        }

        String value = st.balance < 0 ? "--" : Store.formatBalance(st.balance);
        float reserve = st.todayChecked ? dp(62f) : 0f;
        float maxValueW = (x1 - x0) - reserve - dp(28f);
        float valueW = drawFittedValue(canvas, value, x0, valueY, 44f, 23f, MONO_BOLD, C_TEXT, maxValueW);
        txt(canvas, "PTS", x0 + valueW + dp(7f), valueY - dp(2f), 8.2f, MONO, C_MUTED,
                Paint.Align.LEFT, 0.12f);

        if (st.todayChecked) {
            drawStamp(canvas, x1 - dp(27f), valueY - dp(15f));
        }

        String statusText;
        int statusColor;
        if (st.retryCount > 0) {
            statusText = "签到重试中 · " + (st.lastError.isEmpty() ? "稍后自动重试" : st.lastError);
            statusColor = C_RED;
        } else if (!st.todayChecked && !st.lastError.isEmpty()) {
            statusText = st.lastError;
            statusColor = C_RED;
        } else if (st.todayChecked) {
            statusText = "今日已签到 · " + Store.clock(st.lastCheckinTime)
                    + (Store.STATUS_ALREADY.equals(st.lastCheckinStatus) ? " · 服务端已有记录" : "");
            statusColor = C_TEXT;
        } else {
            statusText = "今日尚未签到 · 00:00 自动执行";
            statusColor = C_MUTED;
        }
        txtFit(canvas, statusText, x0, statusY, 10.2f, SANS, statusColor, Paint.Align.LEFT, 0f, x1 - x0);

        String lastText;
        int lastColor;
        if (st.todayChecked && !st.lastError.isEmpty()) {
            lastText = st.lastError;
            lastColor = C_RED;
        } else {
            lastText = st.lastRecordLine.isEmpty() ? "LAST · 暂无记录" : st.lastRecordLine;
            lastColor = st.lastRecordFailed ? C_RED : C_MUTED;
        }
        txtFit(canvas, lastText, x0, lastY, 8.2f, MONO, lastColor, Paint.Align.LEFT, 0.03f, x1 - x0);

        drawButton(canvas, rRefresh, st.busyRefresh ? "同步中…" : "刷新积分",
                st.busyRefresh ? "SYNCING" : "REFRESH", true, st.busyRefresh, pressedId == 4);
        drawButton(canvas, rHistory, "签到历史", "CHECK-IN LEDGER", false, false, pressedId == 5);

        drawBadge(canvas, rExact, "精确闹钟", st.exactOk ? "ON" : "OFF · 点按开启", st.exactOk);
        drawBadge(canvas, rBattery, "后台保活", st.batteryOk ? "已豁免" : "未豁免 · 点按", st.batteryOk);
        drawFooter(canvas, w, h);
    }

    private void drawStamp(Canvas canvas, float cx, float cy) {
        canvas.save();
        canvas.rotate(-9f, cx, cy);
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_RED);
        sp.setAlpha(230);
        sp.setStrokeWidth(dp(1.5f));
        canvas.drawRect(cx - dp(23f), cy - dp(13f), cx + dp(23f), cy + dp(13f), sp);
        sp.setAlpha(110);
        sp.setStrokeWidth(dp(0.7f));
        canvas.drawRect(cx - dp(20f), cy - dp(10f), cx + dp(20f), cy + dp(10f), sp);
        txt(canvas, "已签", cx, cy + dp(4.4f), 11.5f, SERIF, C_RED, Paint.Align.CENTER, 0.08f);
        canvas.restore();
    }

    private void drawDial(Canvas canvas, float cx, float cy, float R) {
        canvas.save();
        canvas.translate(cx, cy);
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_TEXT);
        sp.setAlpha(230);
        sp.setStrokeWidth(dp(1.4f));
        canvas.drawCircle(0, 0, R, sp);
        sp.setAlpha(55);
        sp.setStrokeWidth(dp(0.8f));
        canvas.drawCircle(0, 0, R - dp(8f), sp);

        sp.setPathEffect(new DashPathEffect(new float[]{dp(4f), dp(4f)}, 0f));
        sp.setAlpha(46);
        sp.setStrokeWidth(dp(0.8f));
        canvas.drawLine(-R + dp(18f), 0, R - dp(18f), 0, sp);
        canvas.drawLine(0, -R + dp(18f), 0, R - dp(18f), sp);
        sp.setPathEffect(null);

        for (int i = 0; i < 60; i++) {
            double ang = Math.toRadians(i * 6 - 90);
            boolean major = i % 5 == 0;
            float outer = R - dp(3f);
            float inner = outer - (major ? dp(8f) : dp(4f));
            sp.setColor(C_TEXT);
            sp.setAlpha(major ? 230 : 95);
            sp.setStrokeWidth(major ? dp(1.2f) : dp(0.7f));
            canvas.drawLine((float) (Math.cos(ang) * outer), (float) (Math.sin(ang) * outer),
                    (float) (Math.cos(ang) * inner), (float) (Math.sin(ang) * inner), sp);
        }

        txt(canvas, "00", 0, -R + dp(21f), 7.2f, MONO, C_MUTED, Paint.Align.CENTER, 0f);
        txt(canvas, "06", R - dp(20f), dp(3f), 7.2f, MONO, C_MUTED, Paint.Align.CENTER, 0f);
        txt(canvas, "12", 0, R - dp(12f), 7.2f, MONO, C_MUTED, Paint.Align.CENTER, 0f);
        txt(canvas, "18", -R + dp(20f), dp(3f), 7.2f, MONO, C_MUTED, Paint.Align.CENTER, 0f);

        long now = System.currentTimeMillis();
        long next = st.nextAlarmAt > now ? st.nextAlarmAt : Scheduler.nextMidnight(now);
        long remaining = Math.max(0L, Math.min(86_400_000L, next - now));
        float sweep = 360f * (1f - remaining / 86_400_000f);
        float rr = R - dp(12f);
        rTmp.set(-rr, -rr, rr, rr);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_TEXT);
        sp.setAlpha(235);
        sp.setStrokeWidth(dp(2f));
        if (sweep > 0.2f) canvas.drawArc(rTmp, -90f, Math.min(sweep, 359.8f), false, sp);
        double da = Math.toRadians(-90f + sweep);
        sp.setStyle(Paint.Style.FILL);
        sp.setColor(C_RED);
        sp.setAlpha(255);
        canvas.drawCircle((float) (Math.cos(da) * rr), (float) (Math.sin(da) * rr), dp(2.6f), sp);

        if (R >= dp(34f)) {
            String cd = Store.countdown(remaining);
            float size = R < dp(56f) ? 18f : 23f;
            txt(canvas, cd, 0, dp(5f), size, MONO_BOLD, C_TEXT, Paint.Align.CENTER, 0.04f);
            txt(canvas, st.todayChecked ? "NEXT 00:00" : "TO 00:00", 0, dp(21f), 7.0f, MONO, C_MUTED,
                    Paint.Align.CENTER, 0.14f);
        }
        canvas.restore();
    }

    private void drawButton(Canvas canvas, RectF r, String cn, String en,
                            boolean filled, boolean disabled, boolean pressed) {
        if (r.isEmpty()) return;
        sp.setPathEffect(null);
        if (disabled) {
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(C_TEXT);
            sp.setAlpha(13);
            canvas.drawRect(r, sp);
            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(C_TEXT);
            sp.setAlpha(70);
            sp.setStrokeWidth(dp(1f));
            canvas.drawRect(r, sp);
            txt(canvas, cn, r.centerX(), r.top + dp(21f), 14.5f, SANS_BOLD, a(C_MUTED, 190),
                    Paint.Align.CENTER, 0.05f);
            txt(canvas, en, r.centerX(), r.top + dp(37f), 7.6f, MONO, a(C_MUTED, 150),
                    Paint.Align.CENTER, 0.16f);
            return;
        }
        if (filled) {
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(pressed ? 0xFFD6DCE4 : C_TEXT);
            sp.setAlpha(255);
            canvas.drawRect(r, sp);
            txt(canvas, cn, r.centerX(), r.top + dp(21f), 14.5f, SANS_BOLD, C_BG,
                    Paint.Align.CENTER, 0.05f);
            txt(canvas, en, r.centerX(), r.top + dp(37f), 7.6f, MONO, a(C_BG, 190),
                    Paint.Align.CENTER, 0.16f);
        } else {
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(C_TEXT);
            sp.setAlpha(pressed ? 34 : 10);
            canvas.drawRect(r, sp);
            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(C_TEXT);
            sp.setAlpha(220);
            sp.setStrokeWidth(dp(1.1f));
            canvas.drawRect(r, sp);
            txt(canvas, cn, r.centerX(), r.top + dp(21f), 14.5f, SANS_BOLD, C_TEXT,
                    Paint.Align.CENTER, 0.05f);
            txt(canvas, en, r.centerX(), r.top + dp(37f), 7.6f, MONO, C_MUTED,
                    Paint.Align.CENTER, 0.16f);
        }
    }

    private void drawBadge(Canvas canvas, RectF r, String label, String value, boolean ok) {
        if (r.isEmpty()) return;
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.FILL);
        sp.setColor(C_SURFACE);
        sp.setAlpha(220);
        canvas.drawRect(r, sp);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(ok ? C_TEXT : C_RED);
        sp.setAlpha(ok ? 150 : 220);
        sp.setStrokeWidth(dp(1.0f));
        canvas.drawRect(r, sp);
        txt(canvas, label, r.left + dp(9f), r.top + dp(13f), 7.6f, MONO, C_MUTED,
                Paint.Align.LEFT, 0.08f);
        tp.setTypeface(MONO_BOLD);
        tp.setTextSize(9.6f * density);
        tp.setColor(ok ? C_TEXT : C_RED);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setLetterSpacing(0.02f);
        String v = fit(value, 9.6f, MONO_BOLD, 0.02f, r.width() - dp(18f));
        canvas.drawText(v, r.left + dp(9f), r.top + dp(27f), tp);
        tp.setLetterSpacing(0f);
    }

    private void drawLogin(Canvas canvas, int w, int h) {
        clearHitRects();
        drawHeader(canvas, w, "连接 WorkBuddy", "CONNECT · BROWSER OAUTH", false);
        float x0 = dp(26f);
        float x1 = w - dp(26f);

        RectF primary = new RectF();
        RectF history = new RectF();
        RectF[] badges = new RectF[2];
        computeBottom(w, h, primary, history, badges);
        rRefresh.set(primary);
        rHistory.setEmpty();

        float regionTop = dp(118f);
        float regionBottom = primary.top - dp(10f);
        float avail = regionBottom - regionTop;
        float R = Math.max(dp(38f), Math.min(dp(52f), (avail - dp(150f)) / 2f));
        float cx = w / 2f;
        float cy = regionTop + avail * 0.40f;

        drawAuthMotif(canvas, cx, cy, R);

        String title;
        String hint1;
        String hint2;
        if (st.loggingIn) {
            title = "等待" + (st.pendingRealmLabel.isEmpty() ? "" : st.pendingRealmLabel) + "授权…";
            hint1 = "请在浏览器完成登录，完成后自动返回";
            hint2 = "最长等待 10 分钟 · 可随时取消";
        } else if (st.authExpired) {
            title = "登录已过期";
            hint1 = "重新授权即可恢复自动签到，历史记录仍保留";
            hint2 = "凭证仅保存在本机应用私有空间";
        } else {
            title = "连接你的 WorkBuddy 账号";
            hint1 = "浏览器授权一次 · 无需在本应用输入密码";
            hint2 = "每日 00:00 自动签到 · 后台常驻极低功耗";
        }
        float titleY = cy + R + dp(36f);
        txtFit(canvas, title, cx, titleY, 16.0f, SANS_BOLD, C_TEXT, Paint.Align.CENTER, 0.04f, x1 - x0);
        txtFit(canvas, hint1, cx, titleY + dp(21f), 9.5f, SANS, C_MUTED, Paint.Align.CENTER, 0f, x1 - x0);
        txtFit(canvas, hint2, cx, titleY + dp(37f), 9.5f, SANS, C_MUTED, Paint.Align.CENTER, 0f, x1 - x0);
        if (!st.error.isEmpty()) {
            txtFit(canvas, st.error, cx, primary.top - dp(12f), 9.4f, SANS, C_RED,
                    Paint.Align.CENTER, 0f, x1 - x0);
        }

        if (st.loggingIn) {
            rCancel.set(primary);
            drawButton(canvas, primary, "取消等待", "CANCEL", false, false, pressedId == 3);
        } else {
            float gap = dp(8f);
            float w1 = (x1 - x0 - gap) * 0.56f;
            rLoginCn.set(x0, primary.top, x0 + w1, primary.bottom);
            rLoginGlobal.set(x0 + w1 + gap, primary.top, x1, primary.bottom);
            drawButton(canvas, rLoginCn, "国内版登录", "WORKBUDDY CN", true, false, pressedId == 1);
            drawButton(canvas, rLoginGlobal, "国际版登录", "WORKBUDDY GLOBAL", false, false, pressedId == 2);
        }
        drawFooter(canvas, w, h);
    }

    private void drawAuthMotif(Canvas canvas, float cx, float cy, float R) {
        canvas.save();
        canvas.translate(cx, cy);
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(C_TEXT);
        sp.setAlpha(230);
        sp.setStrokeWidth(dp(1.3f));
        canvas.drawCircle(0, 0, R, sp);
        sp.setAlpha(70);
        sp.setStrokeWidth(dp(0.8f));
        canvas.drawCircle(0, 0, R - dp(8f), sp);
        sp.setAlpha(90);
        canvas.drawCircle(0, 0, R * 0.56f, sp);

        sp.setPathEffect(new DashPathEffect(new float[]{dp(4f), dp(4f)}, 0f));
        sp.setAlpha(50);
        canvas.drawLine(-R - dp(14f), 0, R + dp(14f), 0, sp);
        canvas.drawLine(0, -R - dp(14f), 0, R + dp(14f), sp);
        sp.setPathEffect(null);

        for (int i = 0; i < 24; i++) {
            double ang = Math.toRadians(i * 15 - 90);
            if (i % 6 == 0) continue;
            float outer = R - dp(2f);
            float inner = outer - (i % 2 == 0 ? dp(5f) : dp(3f));
            sp.setColor(C_TEXT);
            sp.setAlpha(i % 2 == 0 ? 210 : 110);
            sp.setStrokeWidth(i % 2 == 0 ? dp(1.0f) : dp(0.7f));
            canvas.drawLine((float) (Math.cos(ang) * outer), (float) (Math.sin(ang) * outer),
                    (float) (Math.cos(ang) * inner), (float) (Math.sin(ang) * inner), sp);
        }

        txt(canvas, "WB", 0, dp(2f), 19.0f, MONO_BOLD, C_TEXT, Paint.Align.CENTER, 0.06f);
        txt(canvas, "OAUTH", 0, dp(17f), 6.6f, MONO, C_MUTED, Paint.Align.CENTER, 0.16f);

        sp.setStyle(Paint.Style.FILL);
        sp.setColor(C_RED);
        sp.setAlpha(240);
        float q = R * 0.70f;
        canvas.drawRect(q - dp(2.4f), -q - dp(2.4f), q + dp(2.4f), -q + dp(2.4f), sp);
        canvas.restore();
    }

    /** Row of account switch chips + a manage chip; also shows the X/Y summary. */
    private void drawAccountChips(Canvas canvas, int w) {
        chipRects.clear();
        chipIds.clear();
        float x0 = dp(26f);
        float x1 = w - dp(26f);
        float chipY = dp(112f);
        float chipH = dp(30f);
        float manageW = dp(62f);
        float gap = dp(6f);
        float limit = x1 - manageW - gap;
        float x = x0;
        int n = st.accounts.size();
        for (int i = 0; i < n; i++) {
            UiState.AccountUi ac = st.accounts.get(i);
            float avail = limit - x;
            if (avail < dp(56f)) break;
            String label = ac.label;
            float tw = widthOf(label, 9.5f, SANS_BOLD, 0f) + dp(6f);
            float cw = tw + dp(18f);
            if (cw > avail) {
                label = fit(label, 9.5f, SANS_BOLD, 0f, avail - dp(18f) - dp(6f));
                cw = avail;
            }
            RectF r = new RectF(x, chipY, x + cw, chipY + chipH);
            chipRects.add(r);
            chipIds.add(ac.id);
            drawChip(canvas, r, label, ac.active, ac.statusFailed, pressedId == 100 + i);
            x += cw + gap;
        }
        rAccountsBtn.set(x1 - manageW, chipY, x1, chipY + chipH);
        drawChip(canvas, rAccountsBtn, "管理 ⚙", false, false, pressedId == 9);
        txt(canvas, "ACCOUNTS " + st.doneCount + "/" + st.totalCount + " SIGNED TODAY",
                x0, chipY + chipH + dp(14f), 7.6f, MONO, C_MUTED, Paint.Align.LEFT, 0.10f);
    }

    private void drawChip(Canvas canvas, RectF r, String label, boolean active,
                          boolean failed, boolean pressed) {
        sp.setPathEffect(null);
        sp.setStyle(Paint.Style.FILL);
        if (active) {
            sp.setColor(pressed ? 0xFFD6DCE4 : C_TEXT);
            sp.setAlpha(255);
        } else {
            sp.setColor(failed ? a(C_RED, 26) : C_SURFACE);
            sp.setAlpha(pressed ? 60 : 220);
        }
        canvas.drawRect(r, sp);
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(active ? C_TEXT : (failed ? C_RED : C_MUTED));
        sp.setAlpha(active ? 255 : (failed ? 230 : 140));
        sp.setStrokeWidth(dp(active ? 1.4f : 0.9f));
        canvas.drawRect(r, sp);
        txt(canvas, label, r.centerX(), r.centerY() + dp(3.4f), 9.5f, SANS_BOLD,
                active ? C_BG : (failed ? C_RED : C_TEXT), Paint.Align.CENTER, 0.03f);
    }

    /** Account management page: switch active, delete (two-tap), add new. */
    private void drawAccounts(Canvas canvas, int w, int h) {
        clearHitRects();
        chipIndexReset();
        int n = st.accounts.size();
        drawHeader(canvas, w, "账号管理", "ACCOUNTS · " + n + " CONNECTED · TAP TO SWITCH", true);
        float x0 = dp(26f);
        float x1 = w - dp(26f);
        float listTop = dp(120f);
        float listBottom = h - dp(104f);
        float listH = listBottom - listTop;
        float itemH = dp(86f);
        float contentH = Math.max(n, 1) * itemH;
        maxScroll = Math.max(0f, contentH - listH);
        if (scrollY > maxScroll) scrollY = maxScroll;
        if (scrollY < 0f) scrollY = 0f;

        if (n == 0) {
            float cy = listTop + listH * 0.4f;
            txt(canvas, "还没有账号", w / 2f, cy, 16.0f, SANS_BOLD, C_TEXT, Paint.Align.CENTER, 0.06f);
            txt(canvas, "点下方按钮添加第一个 WorkBuddy 账号", w / 2f, cy + dp(24f), 9.5f, SANS,
                    C_MUTED, Paint.Align.CENTER, 0f);
        } else {
            canvas.save();
            canvas.clipRect(x0 - dp(2f), listTop, x1 + dp(2f), listBottom);
            for (int i = 0; i < n; i++) {
                UiState.AccountUi ac = st.accounts.get(i);
                float top = listTop + i * itemH - scrollY;
                if (top + itemH < listTop || top > listBottom) continue;
                rowRects.add(new RectF(x0, top, x1, top + itemH - dp(8f)));
                rowIds.add(ac.id);

                sp.setPathEffect(null);
                sp.setStyle(Paint.Style.FILL);
                sp.setColor(C_SURFACE);
                sp.setAlpha(220);
                canvas.drawRect(x0, top, x1, top + itemH - dp(8f), sp);
                sp.setStyle(Paint.Style.STROKE);
                sp.setColor(ac.active ? C_TEXT : C_MUTED);
                sp.setAlpha(ac.active ? 235 : 110);
                sp.setStrokeWidth(dp(ac.active ? 1.6f : 1.0f));
                canvas.drawRect(x0, top, x1, top + itemH - dp(8f), sp);

                // delete (two-tap confirm)
                float delW = dp(64f);
                float delH = dp(24f);
                RectF del = new RectF(x1 - dp(12f) - delW, top + dp(10f), x1 - dp(12f), top + dp(10f) + delH);
                delRects.add(del);
                boolean confirming = ac.id.equals(pendingDeleteId);
                sp.setStyle(Paint.Style.FILL);
                sp.setColor(confirming ? C_RED : C_TEXT);
                sp.setAlpha(confirming ? 40 : 10);
                canvas.drawRect(del, sp);
                sp.setStyle(Paint.Style.STROKE);
                sp.setColor(confirming ? C_RED : C_MUTED);
                sp.setAlpha(confirming ? 235 : 130);
                sp.setStrokeWidth(dp(1.0f));
                canvas.drawRect(del, sp);
                txt(canvas, confirming ? "确认删除" : "删除", del.centerX(), del.centerY() + dp(3.4f),
                        9.0f, SANS_BOLD, confirming ? C_RED : C_MUTED, Paint.Align.CENTER, 0.04f);

                // name + active dot
                txt(canvas, ac.active ? "● " : "   ", x0 + dp(14f), top + dp(30f), 11.0f, SANS_BOLD,
                        C_RED, Paint.Align.LEFT, 0f);
                txtFit(canvas, ac.label, x0 + dp(34f), top + dp(30f), 15.0f, SANS_BOLD,
                        ac.active ? C_TEXT : a(C_TEXT, 190), Paint.Align.LEFT, 0.02f,
                        x1 - dp(80f) - x0 - dp(34f));
                txt(canvas, ac.regionLabel, x0 + dp(14f), top + dp(50f), 8.0f, MONO, C_MUTED,
                        Paint.Align.LEFT, 0.06f);
                txt(canvas, ac.balanceText, x0 + dp(14f), top + dp(66f), 8.4f, MONO, C_MUTED,
                        Paint.Align.LEFT, 0.03f);

                // status chip
                float chipW = dp(46f);
                float chipH = dp(20f);
                float chipTop = top + dp(46f);
                float chipLeft = x1 - dp(12f) - chipW;
                boolean bad = ac.statusFailed;
                sp.setStyle(Paint.Style.FILL);
                sp.setColor(bad ? C_RED : C_TEXT);
                sp.setAlpha(bad ? 26 : 12);
                canvas.drawRect(chipLeft, chipTop, chipLeft + chipW, chipTop + chipH, sp);
                sp.setStyle(Paint.Style.STROKE);
                sp.setColor(bad ? C_RED : C_TEXT);
                sp.setAlpha(bad ? 230 : 170);
                sp.setStrokeWidth(dp(0.9f));
                canvas.drawRect(chipLeft, chipTop, chipLeft + chipW, chipTop + chipH, sp);
                txt(canvas, ac.statusLabel, chipLeft + chipW / 2f, chipTop + dp(13.6f), 9.0f,
                        SANS_BOLD, bad ? C_RED : C_TEXT, Paint.Align.CENTER, 0.04f);
            }
            canvas.restore();

            if (maxScroll > 0f) {
                float trackX = w - dp(17f);
                float thumbH = Math.max(dp(26f), listH * (listH / contentH));
                float travel = listH - thumbH;
                float thumbTop = listTop + (maxScroll <= 0 ? 0 : (scrollY / maxScroll) * travel);
                sp.setStyle(Paint.Style.FILL);
                sp.setColor(C_TEXT);
                sp.setAlpha(28);
                canvas.drawRect(trackX - dp(1f), listTop, trackX + dp(1f), listBottom, sp);
                sp.setAlpha(140);
                canvas.drawRect(trackX - dp(1f), thumbTop, trackX + dp(1f), thumbTop + thumbH, sp);
            }
        }

        float abTop = h - dp(92f);
        rAddAccount.set(x0, abTop, x1, abTop + dp(50f));
        drawButton(canvas, rAddAccount, "＋ 添加新账号", "ADD ACCOUNT · CN / GLOBAL", true, false,
                pressedId == 11);
        drawFooter(canvas, w, h);
    }

    private void drawHistory(Canvas canvas, int w, int h) {
        clearHitRects();
        int n = st.history.size();
        drawHeader(canvas, w, "签到历史", "CHECK-IN LEDGER · " + n + " RECORDS", true);
        float x0 = dp(26f);
        float x1 = w - dp(26f);
        float listTop = dp(120f);
        float listBottom = h - dp(24f);
        float listH = listBottom - listTop;
        float itemH = dp(66f);
        float contentH = n * itemH;
        maxScroll = Math.max(0f, contentH - listH);
        if (scrollY > maxScroll) scrollY = maxScroll;
        if (scrollY < 0f) scrollY = 0f;

        if (n == 0) {
            float cy = listTop + listH * 0.44f;
            txt(canvas, "尚无签到记录", w / 2f, cy, 16.0f, SANS_BOLD, C_TEXT, Paint.Align.CENTER, 0.06f);
            txt(canvas, "零点自动签到后，记录会出现在这里", w / 2f, cy + dp(24f), 9.5f, SANS,
                    C_MUTED, Paint.Align.CENTER, 0f);
            return;
        }

        canvas.save();
        canvas.clipRect(x0 - dp(2f), listTop, x1 + dp(2f), listBottom);
        float xText = x0 + dp(28f);
        for (int i = 0; i < n; i++) {
            Store.Record r = st.history.get(i);
            float top = listTop + i * itemH - scrollY;
            if (top + itemH < listTop || top > listBottom) continue;
            boolean ok = r.ok();

            // timeline rail + node
            sp.setPathEffect(null);
            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(C_TEXT);
            sp.setAlpha(40);
            sp.setStrokeWidth(dp(0.9f));
            float railX = x0 + dp(11f);
            canvas.drawLine(railX, top, railX, top + itemH, sp);
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(ok ? C_TEXT : C_RED);
            sp.setAlpha(240);
            canvas.drawCircle(railX, top + dp(22f), dp(3.6f), sp);
            if (i == 0) {
                sp.setStyle(Paint.Style.STROKE);
                sp.setStrokeWidth(dp(0.9f));
                sp.setAlpha(140);
                canvas.drawCircle(railX, top + dp(22f), dp(6.4f), sp);
            }

            // date + time
            txt(canvas, Store.dateShort(r.t), xText, top + dp(25f), 13.5f, MONO_BOLD, C_TEXT,
                    Paint.Align.LEFT, 0.02f);
            float dateW = widthOf(Store.dateShort(r.t), 13.5f, MONO_BOLD, 0.02f);
            txt(canvas, Store.clock(r.t), xText + dateW + dp(8f), top + dp(25f), 9.0f, MONO, C_MUTED,
                    Paint.Align.LEFT, 0.02f);

            // status chip
            float chipW = dp(38f);
            float chipH = dp(19f);
            float chipRight = x1;
            float chipTop = top + dp(9f);
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(ok ? C_TEXT : C_RED);
            sp.setAlpha(ok ? 12 : 26);
            canvas.drawRect(chipRight - chipW, chipTop, chipRight, chipTop + chipH, sp);
            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(ok ? C_TEXT : C_RED);
            sp.setAlpha(ok ? 170 : 230);
            sp.setStrokeWidth(dp(0.9f));
            canvas.drawRect(chipRight - chipW, chipTop, chipRight, chipTop + chipH, sp);
            txt(canvas, r.statusLabel(), chipRight - chipW / 2f, chipTop + dp(13.2f), 9.2f, SANS_BOLD,
                    ok ? C_TEXT : C_RED, Paint.Align.CENTER, 0.05f);

            // message
            String msg = r.message == null || r.message.trim().isEmpty()
                    ? (ok ? "签到完成" : "签到失败") : r.message.trim();
            txtFit(canvas, msg, xText, top + dp(43f), 10.2f, SANS, ok ? a(C_TEXT, 228) : C_RED,
                    Paint.Align.LEFT, 0f, x1 - xText);

            // balance + account + source
            String bal = r.balance >= 0 ? "余额 " + Store.formatBalance(r.balance) + " 积分" : "余额未刷新";
            if (r.accountName != null && !r.accountName.isEmpty()) {
                bal = bal + " · " + r.accountName;
            }
            txtFit(canvas, bal, xText, top + dp(57f), 8.0f, MONO, C_MUTED, Paint.Align.LEFT, 0.03f,
                    x1 - xText - dp(84f));
            txt(canvas, sourceLabel(r.source), x1, top + dp(57f), 7.4f, MONO, C_MUTED,
                    Paint.Align.RIGHT, 0.08f);

            sp.setStyle(Paint.Style.STROKE);
            sp.setColor(C_TEXT);
            sp.setAlpha(22);
            sp.setStrokeWidth(dp(0.7f));
            canvas.drawLine(xText, top + itemH - dp(1f), x1, top + itemH - dp(1f), sp);
        }
        canvas.restore();

        if (maxScroll > 0f) {
            float trackX = w - dp(17f);
            float trackH = listH;
            float thumbH = Math.max(dp(26f), trackH * (listH / contentH));
            float travel = trackH - thumbH;
            float thumbTop = listTop + (maxScroll <= 0 ? 0 : (scrollY / maxScroll) * travel);
            sp.setStyle(Paint.Style.FILL);
            sp.setColor(C_TEXT);
            sp.setAlpha(28);
            canvas.drawRect(trackX - dp(1f), listTop, trackX + dp(1f), listBottom, sp);
            sp.setAlpha(140);
            canvas.drawRect(trackX - dp(1f), thumbTop, trackX + dp(1f), thumbTop + thumbH, sp);
        }
    }

    private String sourceLabel(String source) {
        if (source == null) return "AUTO";
        switch (source) {
            case "manual":
                return "MANUAL";
            case "catchup":
                return "CATCH-UP";
            case "boot":
                return "BOOT";
            case "auth":
                return "AUTH";
            case "service":
            case "alarm":
            default:
                return "AUTO";
        }
    }

    // ------------------------------------------------------------------ touch

    private boolean scrollablePage() {
        return page == PAGE_HISTORY || page == PAGE_ACCOUNTS;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float x = ev.getX();
        float y = ev.getY();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = y;
                lastY = y;
                dragging = false;
                pressedId = hit(x, y);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (scrollablePage() && pressedId == 0) {
                    if (Math.abs(y - downY) > dp(5f)) dragging = true;
                    if (dragging) {
                        float dy = lastY - y;
                        scrollY = Math.max(0f, Math.min(maxScroll, scrollY + dy));
                        invalidate();
                    }
                    lastY = y;
                } else if (pressedId != 0 && !inside(pressedId, x, y)) {
                    pressedId = 0;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                int up = hit(x, y);
                int down = pressedId;
                boolean wasDrag = dragging;
                pressedId = 0;
                dragging = false;
                invalidate();
                if (listener == null) return true;
                if (scrollablePage() && down == 8 && up == 8 && !wasDrag) {
                    listener.onBack();
                    return true;
                }
                if (!wasDrag && up != 0 && up == down) dispatch(up);
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressedId = 0;
                dragging = false;
                invalidate();
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    private boolean inside(int id, float x, float y) {
        switch (id) {
            case 1:
                return rLoginCn.contains(x, y);
            case 2:
                return rLoginGlobal.contains(x, y);
            case 3:
                return rCancel.contains(x, y);
            case 4:
                return rRefresh.contains(x, y);
            case 5:
                return rHistory.contains(x, y);
            case 6:
                return rExact.contains(x, y);
            case 7:
                return rBattery.contains(x, y);
            case 8:
                return rBack.contains(x, y);
            case 9:
                return rAccountsBtn.contains(x, y);
            case 11:
                return rAddAccount.contains(x, y);
            default:
                if (id >= 30 && id - 30 < delRects.size()) {
                    return delRects.get(id - 30).contains(x, y);
                }
                if (id >= 20 && id - 20 < rowRects.size()) {
                    return rowRects.get(id - 20).contains(x, y);
                }
                if (id >= 100 && id - 100 < chipRects.size()) {
                    return chipRects.get(id - 100).contains(x, y);
                }
                return false;
        }
    }

    private int hit(float x, float y) {
        if (page == PAGE_HISTORY) {
            return rBack.contains(x, y) ? 8 : 0;
        }
        if (page == PAGE_ACCOUNTS) {
            if (rBack.contains(x, y)) return 8;
            if (rAddAccount.contains(x, y)) return 11;
            for (int i = 0; i < delRects.size(); i++) {
                if (delRects.get(i).contains(x, y)) return 30 + i;
            }
            for (int i = 0; i < rowRects.size(); i++) {
                if (rowRects.get(i).contains(x, y)) return 20 + i;
            }
            return 0;
        }
        // dashboard chips sit above everything else
        for (int i = 0; i < chipRects.size(); i++) {
            if (chipRects.get(i).contains(x, y)) return 100 + i;
        }
        if (rAccountsBtn.contains(x, y)) return 9;
        if (rLoginCn.contains(x, y)) return 1;
        if (rLoginGlobal.contains(x, y)) return 2;
        if (rCancel.contains(x, y)) return 3;
        if (st.loggedIn && !st.authExpired) {
            if (rRefresh.contains(x, y) && !st.busyRefresh) return 4;
            if (rHistory.contains(x, y)) return 5;
            if (rExact.contains(x, y)) return 6;
            if (rBattery.contains(x, y)) return 7;
        }
        return 0;
    }

    private void dispatch(int id) {
        if (id >= 100 && id - 100 < chipIds.size()) {
            listener.onSelectAccount(chipIds.get(id - 100));
            return;
        }
        if (id >= 20 && id - 20 < rowIds.size()) {
            pendingDeleteId = "";
            listener.onSelectAccount(rowIds.get(id - 20));
            return;
        }
        if (id >= 30 && id - 30 < rowIds.size()) {
            String accId = rowIds.get(id - 30);
            if (!accId.equals(pendingDeleteId)) {
                // First tap arms the confirmation; second tap deletes.
                pendingDeleteId = accId;
                invalidate();
                return;
            }
            pendingDeleteId = "";
            listener.onDeleteAccount(accId);
            return;
        }
        switch (id) {
            case 1:
                listener.onLogin(false);
                break;
            case 2:
                listener.onLogin(true);
                break;
            case 3:
                listener.onCancelLogin();
                break;
            case 4:
                listener.onRefresh();
                break;
            case 5:
                listener.onOpenHistory();
                break;
            case 6:
                listener.onExactAlarm();
                break;
            case 7:
                listener.onBattery();
                break;
            case 8:
                listener.onBack();
                break;
            case 9:
                listener.onOpenAccounts();
                break;
            case 11:
                listener.onAddAccount();
                break;
            default:
                break;
        }
    }
}
