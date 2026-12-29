package com.avan.tinyasrfa;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Foreground service holding the floating Dot A button over other apps.
 * The overlay window is FLAG_NOT_FOCUSABLE so the host app (WhatsApp,
 * Telegram, ...) keeps input focus and its cursor while we record/insert.
 *
 * States: idle button -> recording pill -> finishing/inserting progress
 * capsule -> undo capsule, or preview card fallback. Long operations run
 * off the UI thread / in chunks; the button itself never blocks.
 *
 * v1.4: Calm Dark look, tiny FA/EN on the button (long-press switches
 * language), live committed typing into the focused field with the
 * partial shown in the expanded pill, bail-out to preview + auto-copy.
 */
public class OverlayService extends Service {
    static final String ACTION_SHOW = "com.avan.tinyasrfa.SHOW_FLOATING";
    static final String ACTION_HIDE = "com.avan.tinyasrfa.HIDE_FLOATING";
    private static final String CHANNEL_ID = "floating_button";
    private static final int NOTIF_ID = 1001;

    private enum State { IDLE, RECORDING, BUSY, UNDO, PREVIEW }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private FrameLayout overlayRoot;
    private WindowManager.LayoutParams params;
    private FrameLayout dismissRoot;
    private WindowManager.LayoutParams dismissParams;
    private State state = State.IDLE;
    private boolean overlayAdded = false;
    private boolean dismissShown = false;
    private long recordStartMs = 0;
    private boolean discardResult = false;
    private boolean insertCancelled = false;
    private InsertService.UndoToken lastUndo;
    private TextView timerView;
    private TextView partialView;
    private Ui.WaveformView waveView;
    /** Live-typing session for the current dictation, or null. */
    private InsertService.LiveSession live;
    private String livePrefix = "";
    private String dictationLang = TextLogic.LANG_FA;
    private boolean liveNoteShown = false;
    private boolean liveSlow = false;
    private TextView busyLabel;
    private Button busyCancel;
    private Typeface faFont;

    private final Runnable timerTick = new Runnable() {
        @Override public void run() {
            try {
                if (state != State.RECORDING) return;
                long s = (System.currentTimeMillis() - recordStartMs) / 1000;
                if (timerView != null)
                    timerView.setText(L.num(OverlayService.this,
                        String.format(Locale.US, "%02d:%02d", s / 60, s % 60)));
                ui.postDelayed(this, 500);
            } catch (Throwable t) {
                CrashLog.recordCaught("timerTick", t);
            }
        }
    };

    private final Runnable idleFade = () -> {
        if (state == State.IDLE && overlayRoot != null) overlayRoot.setAlpha(0.55f);
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
        CrashLog.breadcrumb("OverlayService onCreate");
        try {
            wm = (WindowManager) getSystemService(WINDOW_SERVICE);
            faFont = Ui.faFont(this, false);
            AsrEngine.get().ensureModel(this, null, null);
        } catch (Throwable t) {
            CrashLog.recordCaught("OverlayService.onCreate", t);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            return onStartCommandInner(intent);
        } catch (Throwable t) {
            // e.g. SecurityException / ForegroundServiceStartNotAllowedException
            // on newer Android/Samsung builds: stop cleanly instead of crashing.
            CrashLog.recordCaught("OverlayService.onStartCommand", t);
            try { Prefs.setFloatingOn(this, false); } catch (Throwable ignored) {}
            try { removeOverlay(); } catch (Throwable ignored) {}
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) {}
            stopSelf();
            return START_NOT_STICKY;
        }
    }

    private int onStartCommandInner(Intent intent) {
        String action = intent == null ? ACTION_SHOW : intent.getAction();
        CrashLog.breadcrumb("OverlayService start: " + action);
        startForegroundWithNotification();
        if (ACTION_HIDE.equals(action)) {
            hideAndStop();
            return START_NOT_STICKY;
        }
        if (!Settings.canDrawOverlays(this)) {
            Prefs.setFloatingOn(this, false);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        Prefs.setFloatingOn(this, true);
        if (!overlayAdded) showOverlay();
        // Not sticky: a background restart could not legally start a
        // microphone foreground service; the user toggles it back on.
        return START_NOT_STICKY;
    }

    @Override public void onConfigurationChanged(
            android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        try {
            // Rotation / fold / multi-window: keep button on-screen.
            if (overlayAdded && params != null) {
                clampParamsToScreen(dp(64), dp(64));
                wm.updateViewLayout(overlayRoot, params);
            }
            if (dismissShown) { hideDismissTarget(); }
        } catch (Throwable t) {
            CrashLog.recordCaught("overlay config change", t);
        }
    }

    @Override public void onDestroy() {
        try {
            ui.removeCallbacksAndMessages(null);
            if (state == State.RECORDING) AsrEngine.get().cancel();
            removeOverlay();
        } catch (Throwable t) { CrashLog.recordCaught("OverlayService.onDestroy", t); }
        super.onDestroy();
    }

    // ---------------- foreground notification ----------------

    private void startForegroundWithNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    L.s(this, "notif_channel"), NotificationManager.IMPORTANCE_LOW);
            ch.setDescription(L.s(this, "notif_channel_desc"));
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent hide = new Intent(this, OverlayService.class).setAction(ACTION_HIDE);
        PendingIntent hidePi = PendingIntent.getService(this, 1, hide,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notif = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle(L.s(this, "notif_title"))
                .setContentText(L.s(this, "notif_text"))
                .setSmallIcon(R.drawable.ic_stat_dot_a)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, L.s(this, "hide"), hidePi).build())
                .setOngoing(true)
                .build();
        // Microphone type from the start: the service is started from the
        // foreground activity with RECORD_AUDIO granted, so recording later
        // from over another app needs no background FGS start / type change.
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                startForeground(NOTIF_ID, notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } catch (Throwable t) {
                // Some Android/Samsung builds are stricter about the
                // microphone type; retry plain (manifest type still applies)
                // and let onStartCommand's guard stop us if that also fails.
                CrashLog.recordCaught("startForeground microphone type", t);
                startForeground(NOTIF_ID, notif);
            }
        } else {
            startForeground(NOTIF_ID, notif);
        }
        CrashLog.breadcrumb("foreground service started");
    }

    private void hideAndStop() {
        Prefs.setFloatingOn(this, false);
        live = null;
        if (state == State.RECORDING) AsrEngine.get().cancel();
        removeOverlay();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    // ---------------- overlay window ----------------

    private void showOverlay() {
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) throw new IllegalStateException("No WindowManager");
        overlayRoot = new FrameLayout(this);
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        int savedX = Prefs.floatX(this), savedY = Prefs.floatY(this);
        int[] screen = screenSize();
        params.x = savedX >= 0 ? clamp(savedX, 0, screen[0] - dp(64)) : screen[0] - dp(76);
        params.y = savedY >= 0 ? clamp(savedY, 0, screen[1] - dp(64)) : screen[1] / 3;
        wm.addView(overlayRoot, params);
        overlayAdded = true;
        showIdleButton();
    }

    private void removeOverlay() {
        hideDismissTarget();
        if (overlayAdded && overlayRoot != null && wm != null) {
            try { wm.removeView(overlayRoot); } catch (Throwable ignored) {}
        }
        overlayAdded = false;
        overlayRoot = null;
    }

    private int[] screenSize() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    private int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    private int dp(int v) { return Ui.dp(this, v); }

    private void setContent(View view) {
        if (overlayRoot == null || view == null) return;
        try {
            overlayRoot.removeAllViews();
            overlayRoot.setAlpha(1f);
            overlayRoot.addView(view);
            wm.updateViewLayout(overlayRoot, params);
        } catch (Throwable t) {
            CrashLog.recordCaught("overlay setContent", t);
        }
    }

    private GradientDrawable cardBg(int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.argb(246, 28, 28, 31));
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), Ui.HAIRLINE);
        return d;
    }

    // ---------------- idle button ----------------

    private void showIdleButton() {
        try { showIdleButtonInner(); }
        catch (Throwable t) { CrashLog.recordCaught("showIdleButton", t); }
    }

    private void showIdleButtonInner() {
        state = State.IDLE;
        Ui.FloatingButtonView btn = new Ui.FloatingButtonView(this);
        btn.setLangCode(TextLogic.langCode(Prefs.language(this)));
        btn.setLayoutParams(new FrameLayout.LayoutParams(dp(64), dp(64)));
        btn.setOnTouchListener(new DragTouchListener(
                () -> onButtonTap(), () -> onButtonLongPress()));
        setContent(btn);
        ui.removeCallbacks(idleFade);
        ui.postDelayed(idleFade, 3000);
    }

    private void onButtonTap() {
        CrashLog.breadcrumb("floating button tapped, state=" + state);
        try {
            onButtonTapInner();
        } catch (Throwable t) {
            CrashLog.recordCaught("onButtonTap", t);
            try { AsrEngine.get().cancel(); } catch (Throwable ignored) {}
            showMessageCapsule(String.format(L.s(this, "error_copied"),
                    t.getClass().getSimpleName()), 3500);
        }
    }

    private void onButtonTapInner() {
        if (!Settings.canDrawOverlays(this)) { hideAndStop(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            showMessageCapsule(L.s(this, "allow_mic_app"), 2600);
            return;
        }
        dictationLang = Prefs.language(this);
        if (!AsrEngine.get().isReadyFor(dictationLang)) {
            showMessageCapsule(String.format(L.s(this, "preparing_model"),
                    L.dictLabel(this, dictationLang)), 2400);
            AsrEngine.get().ensureModel(this, dictationLang,
                    () -> {
                        if (state == State.IDLE
                                && dictationLang.equals(Prefs.language(this)))
                            showIdleButton();
                    },
                    err -> showMessageCapsule(String.format(L.s(this, "model_error"), err), 3500));
            return;
        }
        if (AsrEngine.get().isBusy()) {
            showMessageCapsule(L.s(this, "already_recording_app"), 2200);
            return;
        }
        discardResult = false;
        // Live typing: bind to the field focused right now. No field (or
        // Accessibility off / toggle off) -> v1.3.1 insert-on-stop behavior.
        live = null;
        livePrefix = "";
        liveNoteShown = false;
        liveSlow = false;
        if (Prefs.liveTyping(this)) {
            InsertService svc = InsertService.get();
            if (svc != null) live = svc.beginLive();
        }
        boolean started = AsrEngine.get().start(engineListener, dictationLang);
        if (!started) live = null;
        CrashLog.breadcrumb("engine start returned " + started);
        if (!started) {
            showMessageCapsule(L.s(this, "busy_try"), 2200);
            return;
        }
        recordStartMs = System.currentTimeMillis();
        try {
            showRecordingPill();
            CrashLog.breadcrumb("recording pill shown");
        } catch (Throwable t) {
            CrashLog.recordCaught("showRecordingPill", t);
            AsrEngine.get().cancel();
            showMessageCapsule(L.s(this, "error_recorder"), 3500);
        }
    }

    /** Long-press idle button: switch Farsi / Persian <-> English. */
    private void onButtonLongPress() {
        try {
            if (state != State.IDLE || AsrEngine.get().isBusy()) return;
            String next = TextLogic.otherLang(Prefs.language(this));
            Prefs.setLanguage(this, next);
            CrashLog.breadcrumb("language switched to " + next);
            showIdleButton();
            showMessageCapsule(L.dictLabel(this, next), 1800);
            // Pre-load the other model in the background (one in RAM).
            AsrEngine.get().ensureModel(this, next, null,
                    err -> showMessageCapsule(String.format(L.s(this, "model_error"), err), 3500));
        } catch (Throwable t) {
            CrashLog.recordCaught("onButtonLongPress", t);
        }
    }

    // ---------------- recording pill ----------------

    private void showRecordingPill() {
        state = State.RECORDING;
        int[] screen = screenSize();
        int pillW = Math.min(dp(330), screen[0] - dp(24));
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setLayoutDirection(L.layoutDir(this));
        pill.setBackground(cardBg(24));
        pill.setPadding(dp(16), dp(12), dp(12), dp(12));
        pill.setLayoutParams(new FrameLayout.LayoutParams(pillW,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.text(this, "●", 13, Ui.BLUE, true));
        TextView langChip = Ui.text(this, TextLogic.langCode(dictationLang),
                12, Ui.MUTED, true);
        langChip.setPadding(dp(8), 0, 0, 0);
        top.addView(langChip);
        timerView = Ui.text(this, L.num(this, "00:00"), 15, Ui.TEXT, true);
        timerView.setPadding(dp(8), 0, dp(8), 0);
        top.addView(timerView);
        waveView = new Ui.WaveformView(this, 14);
        top.addView(waveView, new LinearLayout.LayoutParams(0, dp(34), 1f));

        Button stop = Ui.blueButton(this, L.s(this, "stop"), 14);
        stop.setOnClickListener(v -> {
            try {
                CrashLog.breadcrumb("stop tapped");
                discardResult = false;
                AsrEngine.get().stop();
                showBusyCapsule(L.s(this, "finishing"), () -> discardResult = true);
            } catch (Throwable t) {
                CrashLog.recordCaught("stop tap", t);
                showIdleButton();
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(42));
        sp.leftMargin = dp(8);
        top.addView(stop, sp);

        Button cancel = Ui.pillButton(this, "✕", 14);
        cancel.setTextColor(Ui.RED);
        cancel.setOnClickListener(v -> onCancelRecording());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(42), dp(42));
        cp.leftMargin = dp(6);
        top.addView(cancel, cp);
        pill.addView(top);

        // Partial (still-changing) words: up to two lines, tail only.
        partialView = new TextView(this);
        partialView.setText("");
        partialView.setTextSize(16);
        partialView.setTextColor(Ui.MUTED);
        boolean rtl = TextLogic.isRtlLang(dictationLang);
        partialView.setTypeface(rtl ? faFont : Ui.uiFont(this, false));
        partialView.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL
                : View.TEXT_DIRECTION_LTR);
        partialView.setGravity(Gravity.TOP | Gravity.START);
        partialView.setLineSpacing(0, 1.45f);
        partialView.setMaxLines(2);
        partialView.setEllipsize(android.text.TextUtils.TruncateAt.START);
        partialView.setMinHeight(dp(24));
        partialView.setPadding(0, dp(8), dp(4), 0);
        pill.addView(partialView);

        // Dragging the pill moves it too (but not from the buttons).
        pill.setOnTouchListener(new DragTouchListener(null, null));
        clampParamsToScreen(pillW, dp(120));
        setContent(pill);
        ui.removeCallbacks(timerTick);
        ui.post(timerTick);
    }

    /** Cancel while recording: discard, removing any live-typed text. */
    private void onCancelRecording() {
        try {
            CrashLog.breadcrumb("cancel tapped");
            discardResult = true;
            AsrEngine.get().cancel();
            InsertService.LiveSession s = live;
            live = null;
            if (s != null && s.hasInserted()) {
                InsertService svc = InsertService.get();
                if (svc != null) {
                    showBusyCapsule(L.s(this, "cancelling"), null);
                    if (busyCancel != null) busyCancel.setVisibility(View.GONE);
                    svc.cancelLive(s, new InsertService.UndoCallback() {
                        @Override public void onUndone() {
                            showMessageCapsule(L.s(OverlayService.this, "cancelled"), 1500);
                        }
                        @Override public void onUndoFailed(String reason) {
                            showMessageCapsule(L.s(OverlayService.this, "cancelled_left"), 3000);
                        }
                    });
                    return;
                }
            }
            showIdleButton();
        } catch (Throwable t) {
            CrashLog.recordCaught("cancel tap", t);
            showIdleButton();
        }
    }

    private void clampParamsToScreen(int w, int h) {
        int[] screen = screenSize();
        params.x = clamp(params.x, 0, Math.max(0, screen[0] - w));
        params.y = clamp(params.y, 0, Math.max(0, screen[1] - h));
    }

    // ---------------- busy / message / undo capsules ----------------

    private void showBusyCapsule(String label, Runnable onCancel) {
        state = State.BUSY;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(cardBg(999));
        row.setPadding(dp(18), dp(10), dp(10), dp(10));
        busyLabel = Ui.text(this, label, 15, Ui.TEXT, true);
        row.addView(busyLabel);
        busyCancel = Ui.pillButton(this, L.s(OverlayService.this, "cancel"), 13);
        busyCancel.setOnClickListener(v -> {
            if (onCancel != null) onCancel.run();
            showIdleButton();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        cp.leftMargin = dp(10);
        row.addView(busyCancel, cp);
        clampParamsToScreen(dp(280), dp(64));
        setContent(row);
    }

    private void showMessageCapsule(String message, long ms) {
        try { showMessageCapsuleInner(message, ms); }
        catch (Throwable t) {
            CrashLog.recordCaught("showMessageCapsule", t);
            showIdleButton();
        }
    }

    private void showMessageCapsuleInner(String message, long ms) {
        State prev = state;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(cardBg(999));
        row.setPadding(dp(18), dp(12), dp(18), dp(12));
        row.addView(Ui.text(this, message, 14, Ui.TEXT, false));
        clampParamsToScreen(dp(320), dp(64));
        setContent(row);
        ui.postDelayed(() -> {
            if (state == State.IDLE || prev == State.IDLE) showIdleButton();
        }, ms);
        state = State.IDLE;
    }

    private void showUndoCapsule(String label) {
        state = State.UNDO;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(cardBg(999));
        row.setPadding(dp(18), dp(10), dp(10), dp(10));
        row.addView(Ui.text(this, label, 15, Ui.TEXT, true));
        Button undo = Ui.blueButton(this, L.s(OverlayService.this, "undo"), 14);
        undo.setOnClickListener(v -> doUndo());
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(42));
        up.leftMargin = dp(10);
        row.addView(undo, up);
        clampParamsToScreen(dp(280), dp(64));
        setContent(row);
        ui.postDelayed(() -> {
            if (state == State.UNDO) showIdleButton();
        }, 6000);
    }

    private void doUndo() {
        InsertService svc = InsertService.get();
        if (svc == null || lastUndo == null) {
            showMessageCapsule(L.s(OverlayService.this, "undo_unavailable"), 2200);
            return;
        }
        showBusyCapsule(L.s(OverlayService.this, "undoing"), null);
        if (busyCancel != null) busyCancel.setVisibility(View.GONE);
        svc.undo(lastUndo, new InsertService.UndoCallback() {
            @Override public void onUndone() {
                lastUndo = null;
                showMessageCapsule(L.s(OverlayService.this, "undone"), 1600);
            }
            @Override public void onUndoFailed(String reason) {
                showMessageCapsule(reason, 3200);
            }
            // (both route through the guarded capsule above)
        });
    }

    // ---------------- preview fallback ----------------

    private void showPreviewCard(String fullText, String note) {
        showPreviewCard(fullText, note, false);
    }

    private void showPreviewCard(String fullText, String note, boolean withUndo) {
        state = State.PREVIEW;
        int[] screen = screenSize();
        int cardW = Math.min(dp(340), screen[0] - dp(24));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(L.layoutDir(this));
        card.setBackground(cardBg(24));
        card.setPadding(dp(18), dp(14), dp(18), dp(14));
        card.setLayoutParams(new FrameLayout.LayoutParams(cardW,
                FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(new Ui.DotAView(this), new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView title = Ui.text(this, "AvanAva", 15, Ui.TEXT, true);
        title.setPadding(dp(8), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView copied = Ui.text(this, L.s(OverlayService.this, "copied"), 12, Ui.TEXT, true);
        GradientDrawable capBg = new GradientDrawable();
        capBg.setColor(Ui.SURFACE2);
        capBg.setCornerRadius(dp(999));
        capBg.setStroke(dp(1), Ui.HAIRLINE);
        copied.setBackground(capBg);
        copied.setPadding(dp(14), dp(5), dp(14), dp(6));
        head.addView(copied);
        card.addView(head);

        if (note != null && !note.isEmpty()) {
            TextView n = Ui.text(this, note, 12, Ui.MUTED, false);
            n.setPadding(0, dp(8), 0, 0);
            card.addView(n);
        }

        // Tail only: a huge transcript never re-renders in full here.
        TextView body = new TextView(this);
        body.setText(TextLogic.tail(fullText, 800));
        body.setTextSize(17);
        body.setTextColor(Ui.TEXT);
        boolean rtl = TextLogic.isRtlText(fullText);
        body.setTypeface(rtl ? faFont : Ui.uiFont(this, false));
        body.setLineSpacing(0, 1.5f);
        body.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL
                : View.TEXT_DIRECTION_LTR);
        body.setGravity(Gravity.TOP | Gravity.START);
        body.setMaxLines(6);
        body.setEllipsize(android.text.TextUtils.TruncateAt.START);
        body.setPadding(0, dp(10), 0, dp(12));
        card.addView(body);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button copyAgain = Ui.pillButton(this, L.s(OverlayService.this, "copy_again"), 14);
        copyAgain.setOnClickListener(v -> {
            copyToClipboard(fullText);
            showMessageCapsule(L.s(OverlayService.this, "copied"), 1500);
        });
        Button close = Ui.pillButton(this, L.s(OverlayService.this, "close"), 14);
        close.setOnClickListener(v -> showIdleButton());
        if (withUndo && lastUndo != null) {
            Button undoBtn = Ui.pillButton(this, L.s(OverlayService.this, "undo_insert"), 14);
            undoBtn.setOnClickListener(v -> doUndo());
            LinearLayout.LayoutParams pu = new LinearLayout.LayoutParams(0, dp(46), 1f);
            pu.rightMargin = dp(5);
            row.addView(undoBtn, pu);
        }
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        p1.rightMargin = dp(5);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(46), 1f);
        p2.leftMargin = dp(5);
        row.addView(copyAgain, p1);
        row.addView(close, p2);
        card.addView(row);

        params.x = clamp(params.x, dp(8), Math.max(dp(8), screen[0] - cardW - dp(8)));
        params.y = clamp(params.y, dp(8), Math.max(dp(8), screen[1] - dp(320)));
        setContent(card);
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("AvanAva", text));
        } catch (Exception ignored) {}
    }

    // ---------------- engine callbacks ----------------

    private final AsrEngine.Listener engineListener = new AsrEngine.Listener() {
        @Override public void onPartialTail(String tail, int sessionWords) {
            // Partial text arrives via onPartialText; committed via onCommitted.
        }

        @Override public void onPartialText(String partial) {
            try {
                if (state == State.RECORDING && partialView != null) {
                    // Bounded tail only; never render the whole transcript.
                    // Skip identical updates to avoid needless relayout.
                    String tail = TextLogic.tail(partial, 180);
                    if (!tail.contentEquals(partialView.getText()))
                        partialView.setText(tail);
                }
            } catch (Throwable t) {
                CrashLog.recordCaught("overlay onPartialText", t);
            }
        }

        @Override public void onCommitted(String committed, String partial) {
            try {
                if (state != State.RECORDING || discardResult) return;
                InsertService.LiveSession s = live;
                if (s == null || s.bailed || committed == null || committed.isEmpty())
                    return;
                InsertService svc = InsertService.get();
                if (svc == null) { s.bailed = true; noteLiveBailed(); return; }
                if (!s.hasInserted())
                    livePrefix = TextLogic.leadingPrefix(s.charBefore, committed);
                String desired = livePrefix + committed;
                String delta = TextLogic.liveDelta(s.insertedText(), desired);
                boolean ok = delta != null
                        ? svc.liveAppend(s, delta)
                        : svc.liveReconcile(s, desired);
                if (!ok) noteLiveBailed();
            } catch (Throwable t) {
                CrashLog.recordCaught("overlay onCommitted", t);
                if (live != null) live.bailed = true;
                noteLiveBailed();
            }
        }

        private void noteLiveBailed() {
            if (liveNoteShown) return;
            liveNoteShown = true;
            CrashLog.breadcrumb("live typing bailed; preview+copy at stop");
            if (state == State.RECORDING && partialView != null)
                partialView.setText(L.s(OverlayService.this, "live_paused"));
        }

        @Override public void onSlowCpu() {
            try {
                if (live != null && !live.bailed) {
                    liveSlow = true;
                    live.bailed = true; // stop live appends; insert at stop
                    if (state == State.RECORDING && partialView != null)
                        partialView.setText(L.s(OverlayService.this, "slow_cpu"));
                }
            } catch (Throwable t) { CrashLog.recordCaught("onSlowCpu", t); }
        }

        @Override public void onAmplitude(float amp) {
            try {
                if (state == State.RECORDING && waveView != null) waveView.push(amp);
            } catch (Throwable t) {
                CrashLog.recordCaught("overlay onAmplitude", t);
            }
        }

        @Override public void onFinished(String text, int sessionWords) {
            CrashLog.breadcrumb("overlay onFinished, "
                    + (text == null ? 0 : text.length()) + " chars");
            try {
                onFinishedInner(text, sessionWords);
            } catch (Throwable t) {
                CrashLog.recordCaught("overlay onFinished", t);
                showMessageCapsule(String.format(L.s(OverlayService.this, "error_copied"),
                        t.getClass().getSimpleName()), 3500);
            }
        }

        private void onFinishedInner(String text, int sessionWords) {
            if (discardResult) {
                discardResult = false;
                if (state == State.BUSY) showIdleButton();
                return;
            }
            InsertService.LiveSession s = live;
            live = null;
            if (text == null || text.isEmpty()) {
                if (s != null && s.hasInserted()) {
                    InsertService svc0 = InsertService.get();
                    if (svc0 != null) svc0.cancelLive(s, new InsertService.UndoCallback() {
                        @Override public void onUndone() {}
                        @Override public void onUndoFailed(String reason) {}
                    });
                }
                showMessageCapsule(L.s(OverlayService.this, "nothing_heard"), 2000);
                return;
            }
            HistoryStore.save(OverlayService.this, text);
            copyToClipboard(text); // auto-copy in all cases
            InsertService svc = InsertService.get();
            if (s != null && s.hasInserted() && svc != null) {
                // Live-typed session: insert/reconcile the remainder, then
                // Undo removes the whole session.
                lastUndo = s.toToken();
                if (!s.bailed) {
                    String desired = livePrefix + text;
                    if (svc.liveReconcile(s, desired)) {
                        lastUndo = s.toToken();
                        copyToClipboard(text);
                        showUndoCapsule(L.s(OverlayService.this, "inserted"));
                        return;
                    }
                    // Second pass could not be reconciled safely: leave the
                    // live text, final text is already copied.
                    copyToClipboard(text);
                    showPreviewCard(text,
                            L.s(OverlayService.this, "final_copied_note"), true);
                    return;
                }
                if (liveSlow) {
                    // Slow-CPU fallback: insert/reconcile remainder at stop.
                    String desired = livePrefix + text;
                    if (svc.liveReconcile(s, desired)) {
                        lastUndo = s.toToken();
                        showUndoCapsule(L.s(OverlayService.this, "inserted"));
                        return;
                    }
                }
                // Bailed mid-session: part is typed, full text copied.
                showPreviewCard(text,
                        L.s(OverlayService.this, "part_typed_note"), true);
                return;
            }
            if (svc == null) {
                showPreviewCard(text,
                        L.s(OverlayService.this, "a11y_note"));
                return;
            }
            insertCancelled = false;
            showBusyCapsule(L.s(OverlayService.this, "inserting"), () -> {
                insertCancelled = true;
                InsertService svc2 = InsertService.get();
                if (svc2 != null) svc2.cancelInsert();
            });
            svc.insert(text, new InsertService.InsertCallback() {
                @Override public void onProgress(int inserted, int total) {
                    if (state == State.BUSY && busyLabel != null && total > TextLogic.MAX_CHUNK) {
                        int pct = (int) (100L * inserted / total);
                        busyLabel.setText(String.format(L.s(OverlayService.this, "inserting_pct"),
                                L.num(OverlayService.this, String.valueOf(pct))));
                    }
                }
                @Override public void onInserted(InsertService.UndoToken token) {
                    try {
                        lastUndo = token;
                        showUndoCapsule(L.s(OverlayService.this, "inserted"));
                    } catch (Throwable t) {
                        CrashLog.recordCaught("onInserted", t);
                        showIdleButton();
                    }
                }
                @Override public void onFailed(String reason) {
                    try {
                        if (insertCancelled) { showIdleButton(); return; }
                        showPreviewCard(text, String.format(L.s(OverlayService.this, "paste_note"), reason));
                    } catch (Throwable t) {
                        CrashLog.recordCaught("insert onFailed", t);
                        showMessageCapsule(L.s(OverlayService.this, "copied_paste"), 3000);
                    }
                }
                @Override public void onPartial(InsertService.UndoToken token,
                                                 int inserted, String remainder) {
                    try { onPartialInner(token, inserted, remainder); }
                    catch (Throwable t) {
                        CrashLog.recordCaught("insert onPartial", t);
                        showMessageCapsule(L.s(OverlayService.this, "copied_paste"), 3000);
                    }
                }

                private void onPartialInner(InsertService.UndoToken token,
                                            int inserted, String remainder) {
                    lastUndo = token;
                    if (insertCancelled) {
                        showUndoCapsule(L.s(OverlayService.this, "stopped_rest_copied"));
                        return;
                    }
                    showPreviewCard(remainder,
                            L.s(OverlayService.this, "part_inserted_note"), true);
                }
            });
        }

        @Override public void onError(String message) {
            live = null;
            CrashLog.breadcrumb("overlay onError: " + message);
            try {
                showMessageCapsule(String.format(L.s(OverlayService.this, "error"), message), 3500);
            } catch (Throwable t) {
                CrashLog.recordCaught("overlay onError", t);
                try { showIdleButton(); } catch (Throwable ignored) {}
            }
        }
    };

    // ---------------- dragging + dismiss target ----------------

    private class DragTouchListener implements View.OnTouchListener {
        private final Runnable onTap;
        private final Runnable onLongPress;
        private float downRawX, downRawY;
        private int startX, startY;
        private boolean dragged;
        private boolean longPressed;
        private long downMs;
        private Runnable longPressCheck;

        DragTouchListener(Runnable onTap, Runnable onLongPress) {
            this.onTap = onTap;
            this.onLongPress = onLongPress;
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            try {
                return onTouchInner(v, e);
            } catch (Throwable t) {
                CrashLog.recordCaught("overlay onTouch", t);
                return true;
            }
        }

        private boolean onTouchInner(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    startX = params.x;
                    startY = params.y;
                    dragged = false;
                    longPressed = false;
                    downMs = System.currentTimeMillis();
                    overlayRoot.setAlpha(1f);
                    ui.removeCallbacks(idleFade);
                    if (onLongPress != null) {
                        longPressCheck = () -> {
                            if (!dragged && state == State.IDLE) {
                                longPressed = true;
                                ui.post(onLongPress);
                            }
                        };
                        ui.postDelayed(longPressCheck, 550);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int dx = (int) (e.getRawX() - downRawX);
                    int dy = (int) (e.getRawY() - downRawY);
                    if (!dragged && Math.hypot(dx, dy) > dp(10)) {
                        dragged = true;
                        if (longPressCheck != null) ui.removeCallbacks(longPressCheck);
                        if (state == State.IDLE) showDismissTarget();
                    }
                    if (dragged) {
                        int[] screen = screenSize();
                        params.x = clamp(startX + dx, 0, screen[0] - dp(48));
                        params.y = clamp(startY + dy, 0, screen[1] - dp(48));
                        try { wm.updateViewLayout(overlayRoot, params); }
                        catch (Exception ignored) {}
                        highlightDismissIfNear(e.getRawX(), e.getRawY());
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (longPressCheck != null) ui.removeCallbacks(longPressCheck);
                    if (longPressed) return true; // tap already consumed
                    boolean nearDismiss = dragged && state == State.IDLE
                            && isNearDismiss(e.getRawX(), e.getRawY());
                    hideDismissTarget();
                    if (nearDismiss) {
                        // Defer: do not remove the overlay window from inside
                        // its own touch dispatch.
                        ui.post(() -> {
                            try { hideAndStop(); }
                            catch (Throwable t) {
                                CrashLog.recordCaught("hideAndStop", t);
                            }
                        });
                        return true;
                    }
                    if (!dragged && System.currentTimeMillis() - downMs < 400) {
                        // Defer the tap: onTap swaps the overlay content
                        // (button -> recording pill). Running it after this
                        // ACTION_UP dispatch finishes means the touched view
                        // is never detached mid-dispatch.
                        if (onTap != null) ui.post(onTap);
                    } else if (dragged) {
                        snapToEdge();
                    }
                    if (state == State.IDLE) {
                        ui.removeCallbacks(idleFade);
                        ui.postDelayed(idleFade, 3000);
                    }
                    return true;
                }
                default:
                    return false;
            }
        }
    }

    private void snapToEdge() {
        int[] screen = screenSize();
        int w = overlayRoot.getWidth() > 0 ? overlayRoot.getWidth() : dp(64);
        int targetX = (params.x + w / 2 < screen[0] / 2) ? dp(8) : screen[0] - w - dp(8);
        final int fromX = params.x;
        final long start = System.currentTimeMillis();
        final Runnable step = new Runnable() {
            @Override public void run() {
                float f = Math.min(1f, (System.currentTimeMillis() - start) / 180f);
                params.x = (int) (fromX + (targetX - fromX) * f);
                try { wm.updateViewLayout(overlayRoot, params); } catch (Exception ignored) {}
                if (f < 1f) ui.postDelayed(this, 16);
                else Prefs.setFloatPos(OverlayService.this, params.x, params.y);
            }
        };
        ui.post(step);
    }

    private void showDismissTarget() {
        if (dismissShown) return;
        dismissRoot = new FrameLayout(this);
        TextView x = Ui.text(this, "✕", 26, Ui.TEXT, true);
        x.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.argb(230, 36, 36, 40));
        bg.setStroke(dp(1), Ui.HAIRLINE);
        x.setBackground(bg);
        dismissRoot.addView(x, new FrameLayout.LayoutParams(dp(72), dp(72)));
        dismissParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        int[] screen = screenSize();
        dismissParams.gravity = Gravity.TOP | Gravity.START;
        dismissParams.x = screen[0] / 2 - dp(36);
        dismissParams.y = screen[1] - dp(150);
        try {
            wm.addView(dismissRoot, dismissParams);
            dismissShown = true;
        } catch (Exception ignored) {}
    }

    private boolean isNearDismiss(float rawX, float rawY) {
        int[] screen = screenSize();
        float cx = screen[0] / 2f;
        float cy = screen[1] - dp(150) + dp(36);
        return Math.hypot(rawX - cx, rawY - cy) < dp(80);
    }

    private void highlightDismissIfNear(float rawX, float rawY) {
        if (!dismissShown || dismissRoot == null) return;
        float s = isNearDismiss(rawX, rawY) ? 1.25f : 1f;
        dismissRoot.setScaleX(s);
        dismissRoot.setScaleY(s);
    }

    private void hideDismissTarget() {
        if (dismissShown && dismissRoot != null) {
            try { wm.removeView(dismissRoot); } catch (Exception ignored) {}
        }
        dismissShown = false;
        dismissRoot = null;
    }
}
