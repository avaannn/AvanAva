package com.avan.tinyasrfa;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * AvanAva — on-device Persian (Farsi) + English speech-to-text with
 * tinyasr (GPL-3.0). Calm Dark exactly (concept 17). v1.5 (final):
 * original home page unchanged except the lower half at 50% size (S5,
 * transcript taller), T1 settings (transparent Dot A logo row, compact
 * groups, no Last crash row), app language English/فارسی with RTL,
 * Dot A status-bar icon, responsiveness pass. Recording/ASR is shared
 * with the overlay via AsrEngine; long transcripts render as a bounded
 * tail so the UI never re-renders thousands of words per update.
 */
public class MainActivity extends Activity {
    // Kept for ContactActivity.
    static final int BG = Ui.BG;
    static final int SURFACE = Ui.SURFACE;
    static final int BLUE = Ui.BLUE;
    static final int TEXT = Ui.TEXT;
    static final int MUTED = Ui.MUTED;

    private static final int REQ_AUDIO = 1;
    private static final int REQ_NOTIF = 2;
    private static final int RENDER_TAIL_CHARS = 3500;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Typeface faFont, faFontBold;
    private TextView result, timer, micLabel, micSub, wordCount, capsule;
    private TextView langValue;
    private Ui.MicButton micBtn;
    private Ui.WaveformView waveform;
    private ScrollView scroll;
    private Switch floatingSwitch;
    private boolean suppressSwitch = false;
    private boolean pendingMicStart = false;
    private String currentLang = TextLogic.LANG_FA;
    private boolean modelReadyUi = false;

    // Settings-sheet views (created when the sheet opens).
    private TextView micState, overlayState, a11yState;
    private TextView settingsDictValue;
    private Switch settingsFloatingSwitch;
    private boolean suppressSettingsSwitch = false;
    private String lastRendered = null;

    private boolean recording = false;
    private long recordStartMs = 0;
    /** Text already on screen before the current recording session. */
    private final StringBuilder committedText = new StringBuilder();
    private int committedWords = 0;
    private String sessionTail = "";
    private int sessionWords = 0;

    private final Runnable timerTick = new Runnable() {
        @Override public void run() {
            if (!recording || timer == null) return;
            long s = (System.currentTimeMillis() - recordStartMs) / 1000;
            timer.setText(L.num(MainActivity.this, String.format(Locale.US,
                    "%02d:%02d", s / 60, s % 60)) + " · " + L.s(MainActivity.this, "on_device"));
            ui.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        CrashLog.install(this);
        CrashLog.breadcrumb("MainActivity onCreate start v1.6");
        try {
            faFont = Ui.faFont(this, false);
            faFontBold = Ui.faFont(this, true);
            currentLang = Prefs.language(this);
            CrashLog.breadcrumb("language=" + currentLang);
            getWindow().getDecorView().setLayoutDirection(L.layoutDir(this));
            getWindow().setStatusBarColor(Ui.BG);
            getWindow().setNavigationBarColor(Ui.BG);
            setContentView(buildUi());
            CrashLog.breadcrumb("main UI built");
            prepareModel(currentLang);
            CrashLog.breadcrumb("MainActivity onCreate done");
        } catch (Throwable t) {
            // Never crash on open: record and show a safe-mode screen where
            // the crash can be viewed/copied and startup retried.
            CrashLog.recordCaught("MainActivity.onCreate", t);
            try { setContentView(buildSafeMode(t)); }
            catch (Throwable t2) { CrashLog.recordCaught("safe mode", t2); }
        }
    }

    /** Minimal fallback if main UI construction ever fails. */
    private View buildSafeMode(Throwable error) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(L.layoutDir(this));
        root.setPadding(dp(24), dp(32), dp(24), dp(24));
        root.setBackgroundColor(Ui.BG);
        root.addView(text("AvanAva", 24, Ui.TEXT, true));
        TextView msg = text(L.s(this, "safe_mode") + "\n\n"
                + error.getClass().getSimpleName()
                + (error.getMessage() != null ? ": " + error.getMessage() : ""),
                15, Ui.MUTED, false);
        msg.setPadding(0, dp(12), 0, dp(20));
        root.addView(msg);
        Button retry = Ui.blueButton(this, L.s(this, "try_again"), 15);
        retry.setOnClickListener(v -> recreate());
        root.addView(retry, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));
        Button crash = Ui.pillButton(this, L.s(this, "last_crash"), 15);
        crash.setOnClickListener(v -> showLastCrash());
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        cp.topMargin = dp(10);
        root.addView(crash, cp);
        return root;
    }

    @Override protected void onResume() {
        super.onResume();
        try { onResumeInner(); }
        catch (Throwable t) { CrashLog.recordCaught("MainActivity.onResume", t); }
    }

    private void onResumeInner() {
        // Language may have been switched by long-pressing the floating button.
        String lang = Prefs.language(this);
        if (!lang.equals(currentLang) && !recording) {
            currentLang = lang;
            applyLanguageUi();
            prepareModel(lang);
        }
        refreshFloatingSwitch();
        refreshSetupStates();
        restoreFloatingIfNeeded();
    }

    private boolean floatingRestoreTried = false;

    /** If the floating button was on before an update killed the service,
     *  restart it once from the foreground activity, fully guarded. */
    private void restoreFloatingIfNeeded() {
        if (floatingRestoreTried) return;
        floatingRestoreTried = true;
        try {
            if (!Prefs.floatingOn(this) || !Settings.canDrawOverlays(this)) return;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) return;
            CrashLog.breadcrumb("restoring floating button after update");
            ui.postDelayed(() -> {
                try {
                    startForegroundService(new Intent(this, OverlayService.class)
                            .setAction(OverlayService.ACTION_SHOW));
                } catch (Throwable t) {
                    CrashLog.recordCaught("restore floating", t);
                }
            }, 600);
        } catch (Throwable t) {
            CrashLog.recordCaught("restoreFloatingIfNeeded", t);
        }
    }

    // ---------------- model / language ----------------

    private void prepareModel(String lang) {
        modelReadyUi = false;
        if (micBtn != null) { micBtn.setEnabled(false); micBtn.setAlpha(0.45f); }
        if (micSub != null)
            micSub.setText(String.format(L.s(this, "preparing_model"),
                    L.dictLabel(this, lang)));
        AsrEngine.get().ensureModel(this, lang, () -> {
            if (!lang.equals(currentLang)) return;
            modelReadyUi = true;
            if (micBtn != null) { micBtn.setEnabled(true); micBtn.setAlpha(1f); }
            if (!recording && micSub != null)
                micSub.setText(L.s(this, "voice_stays"));
        }, err -> {
            if (!lang.equals(currentLang)) return;
            if (micSub != null) {
                micSub.setText(String.format(L.s(this, "model_error"), err));
                micSub.setTextColor(Ui.RED);
            }
        });
    }

    private void applyLanguageUi() {
        // Null-guarded: buildUi() calls this before micSub is created
        // (v1.4 crashed on open with an NPE here).
        if (langValue != null) langValue.setText(L.dictLabel(this, currentLang));
        if (settingsDictValue != null)
            settingsDictValue.setText(L.dictLabel(this, currentLang));
        boolean rtl = TextLogic.isRtlLang(currentLang);
        if (result != null) {
            result.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL
                    : View.TEXT_DIRECTION_LTR);
            result.setTypeface(rtl && faFont != null ? faFont : Ui.uiFont(this, false));
            if (committedText.length() == 0 && sessionTail.isEmpty())
                result.setText(placeholder());
        }
        if (micSub != null) micSub.setTextColor(Ui.MUTED);
    }

    private String placeholder() {
        return L.s(this, TextLogic.isRtlLang(currentLang)
                ? "placeholder_fa" : "placeholder_en");
    }

    private void switchLanguage(String lang) {
        lang = TextLogic.normalizeLang(lang);
        if (lang.equals(currentLang)) return;
        if (recording || AsrEngine.get().isBusy()) {
            toast(L.s(this, "finish_first"));
            return;
        }
        currentLang = lang;
        Prefs.setLanguage(this, lang);
        applyLanguageUi();
        prepareModel(lang);
    }

    // ---------------- UI: Calm Dark exactly ----------------

    private View buildUi() {
        FrameLayout rootFrame = new FrameLayout(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(L.layoutDir(this));
        root.setPadding(dp(20), dp(20), dp(20), dp(12));
        root.setBackgroundColor(Ui.BG);

        // Header: AvanAva ... ⋯
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("AvanAva", 24, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView menu = text("⋯", 22, Ui.TEXT, true);
        menu.setGravity(Gravity.CENTER);
        menu.setBackground(Ui.surfaceBg(this, 999));
        menu.setClickable(true);
        menu.setContentDescription(L.s(this, "settings"));
        menu.setOnClickListener(v -> showSettings());
        header.addView(menu, new LinearLayout.LayoutParams(dp(40), dp(40)));
        root.addView(header);

        // One dark-grey container: LANGUAGE row, transcript, footer.
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(18), dp(16), dp(18), dp(14));
        container.setBackground(Ui.surfaceBg(this, 20));
        LinearLayout.LayoutParams containerP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        containerP.topMargin = dp(18);
        container.setLayoutParams(containerP);

        TextView langLabel = text(L.s(this, "language"), 11, Ui.MUTED, true);
        langLabel.setLetterSpacing(0.14f);
        container.addView(langLabel);

        LinearLayout langRow = new LinearLayout(this);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setGravity(Gravity.CENTER_VERTICAL);
        langRow.setPadding(0, dp(6), 0, dp(12));
        langRow.setClickable(true);
        langRow.setOnClickListener(v -> showLanguagePicker());
        langValue = text(L.dictLabel(this, currentLang), 17, Ui.TEXT, false);
        langRow.addView(langValue, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        langRow.addView(text(L.chevron(this), 20, Ui.MUTED, false));
        container.addView(langRow);
        container.addView(hairline());

        result = new TextView(this);
        result.setText(placeholder());
        result.setTextSize(19);
        result.setTextColor(Ui.TEXT);
        result.setLineSpacing(0, 1.55f);
        result.setGravity(Gravity.TOP | Gravity.START);
        result.setPadding(0, dp(14), 0, dp(10));
        scroll = new ScrollView(this);
        scroll.addView(result);
        container.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        waveform = new Ui.WaveformView(this);
        waveform.setVisibility(View.GONE);
        container.addView(waveform, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(40)));

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        timer = text(L.num(this, "00:00") + " · " + L.s(this, "on_device"),
                13, Ui.MUTED, false);
        foot.addView(timer, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        wordCount = text(L.num(this, "0") + " " + L.s(this, "words"),
                13, Ui.MUTED, false);
        foot.addView(wordCount);
        container.addView(foot);
        root.addView(container);
        applyLanguageUi();

        // Blue round record button + labels.
        micBtn = new Ui.MicButton(this);
        micBtn.setEnabled(false);
        micBtn.setAlpha(0.45f);
        micBtn.setOnClickListener(v -> toggleRecording());
        LinearLayout micRow = new LinearLayout(this);
        micRow.setGravity(Gravity.CENTER);
        micRow.setPadding(0, dp(11), 0, 0);
        // 39dp visual (50% of 78dp) inside a 56dp touch target.
        FrameLayout micHit = new FrameLayout(this);
        micHit.setClickable(true);
        micHit.setOnClickListener(v -> toggleRecording());
        FrameLayout.LayoutParams micP = new FrameLayout.LayoutParams(dp(39), dp(39));
        micP.gravity = Gravity.CENTER;
        micHit.addView(micBtn, micP);
        micRow.addView(micHit, new LinearLayout.LayoutParams(dp(56), dp(48)));
        root.addView(micRow);

        micLabel = text(L.s(this, "tap_record"), 9, Ui.TEXT, true);
        micLabel.setGravity(Gravity.CENTER);
        micLabel.setPadding(0, dp(2), 0, 0);
        root.addView(micLabel);
        micSub = text(L.s(this, "voice_stays"), 8, Ui.MUTED, false);
        micSub.setGravity(Gravity.CENTER);
        micSub.setPadding(0, dp(1), 0, dp(9));
        root.addView(micSub);

        // History / Copy / Share row (one dark-grey container, dividers).
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setBackground(Ui.surfaceBg(this, 16));
        actions.addView(actionCell("◷", L.s(this, "history"), v -> showHistory()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        actions.addView(verticalHairline());
        actions.addView(actionCell("❐", L.s(this, "copy"), v -> copyText(currentText(), true)),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        actions.addView(verticalHairline());
        actions.addView(actionCell("↗", L.s(this, "share"), v -> shareText()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(actions);

        // Floating button row.
        LinearLayout floatRow = new LinearLayout(this);
        floatRow.setOrientation(LinearLayout.HORIZONTAL);
        floatRow.setGravity(Gravity.CENTER_VERTICAL);
        floatRow.setPadding(dp(14), dp(7), dp(10), dp(7));
        floatRow.setMinimumHeight(dp(48));
        floatRow.setBackground(Ui.surfaceBg(this, 16));
        LinearLayout floatTexts = new LinearLayout(this);
        floatTexts.setOrientation(LinearLayout.VERTICAL);
        floatTexts.addView(text(L.s(this, "floating_button"), 10, Ui.TEXT, false));
        floatTexts.addView(text(L.s(this, "floating_sub"), 8, Ui.MUTED, false));
        floatRow.addView(floatTexts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        floatingSwitch = Ui.blueSwitch(this);
        // Set initial state BEFORE attaching the listener so init can never
        // fire turnFloatingOn/Off during onCreate (floating was on pre-update).
        suppressSwitch = true;
        try {
            floatingSwitch.setChecked(Prefs.floatingOn(this)
                    && Settings.canDrawOverlays(this));
        } catch (Throwable t) { CrashLog.recordCaught("switch init", t); }
        suppressSwitch = false;
        floatingSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressSwitch) return;
            if (checked) turnFloatingOn();
            else turnFloatingOff();
        });
        floatingSwitch.setScaleX(0.7f);
        floatingSwitch.setScaleY(0.7f);
        floatRow.addView(floatingSwitch);
        LinearLayout.LayoutParams floatP = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        floatP.topMargin = dp(6);
        root.addView(floatRow, floatP);

        // Tiny footer: name, clickable -> contact page.
        TextView credit = text("Avan Samani", 13, Ui.MUTED, false);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(dp(24), dp(7), dp(24), dp(2));
        credit.setClickable(true);
        credit.setOnClickListener(v ->
                startActivity(new Intent(this, ContactActivity.class)));
        root.addView(credit);

        rootFrame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // "Copied" capsule popup (no tick), hidden until auto-copy.
        capsule = text(L.s(this, "copied"), 14, Ui.TEXT, true);
        capsule.setGravity(Gravity.CENTER);
        GradientDrawable capBg = new GradientDrawable();
        capBg.setColor(Ui.SURFACE2);
        capBg.setCornerRadius(dp(999));
        capBg.setStroke(dp(1), Ui.HAIRLINE);
        capsule.setBackground(capBg);
        capsule.setPadding(dp(26), dp(10), dp(26), dp(11));
        capsule.setAlpha(0f);
        capsule.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams capP = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        capP.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        capP.bottomMargin = dp(96);
        rootFrame.addView(capsule, capP);
        return rootFrame;
    }

    private View hairline() {
        View v = new View(this);
        v.setBackgroundColor(Ui.HAIRLINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private View verticalHairline() {
        View v = new View(this);
        v.setBackgroundColor(Ui.HAIRLINE);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                Math.max(1, dp(1)), LinearLayout.LayoutParams.MATCH_PARENT);
        p.topMargin = dp(12);
        p.bottomMargin = dp(12);
        v.setLayoutParams(p);
        return v;
    }

    private View actionCell(String icon, String label, View.OnClickListener onClick) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, dp(7), 0, dp(6));
        cell.setMinimumHeight(dp(48));
        cell.setClickable(true);
        cell.setOnClickListener(onClick);
        TextView i = text(icon, 11, Ui.TEXT, false);
        i.setGravity(Gravity.CENTER);
        cell.addView(i);
        TextView l = text(label, 8, Ui.TEXT, false);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(2), 0, 0);
        cell.addView(l);
        return cell;
    }

    // ---------------- language picker ----------------

    private void showLanguagePicker() {
        Dialog dialog = sheetDialog();
        LinearLayout root = sheetRoot();
        root.addView(text(L.s(this, "dictation_language"), 20, Ui.TEXT, true));
        TextView hint = text(L.s(this, "picker_hint"), 13, Ui.MUTED, false);
        hint.setPadding(0, dp(4), 0, dp(12));
        root.addView(hint);
        for (String lang : new String[]{TextLogic.LANG_FA, TextLogic.LANG_EN}) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(15), dp(4), dp(15));
            row.setClickable(true);
            row.addView(text(L.dictLabel(this, lang), 17, Ui.TEXT, false),
                    new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (lang.equals(currentLang))
                row.addView(text("✓", 18, Ui.BLUE, true));
            row.setOnClickListener(v -> {
                dialog.dismiss();
                switchLanguage(lang);
            });
            root.addView(row);
            if (lang.equals(TextLogic.LANG_FA)) root.addView(hairline());
        }
        dialog.setContentView(root);
        showSheet(dialog);
    }

    // ---------------- settings sheet (⋯) ----------------

    /**
     * Settings T1 (v1.5): transparent Dot A logo row directly on the page
     * background (no card), compact grouped rows, no Last crash row.
     */
    private void showSettings() {
        Dialog dialog = sheetDialog();
        LinearLayout root = sheetRoot();

        // Logo row: transparent, chevron -> contact page.
        LinearLayout logoRow = new LinearLayout(this);
        logoRow.setOrientation(LinearLayout.HORIZONTAL);
        logoRow.setGravity(Gravity.CENTER_VERTICAL);
        logoRow.setPadding(dp(2), dp(2), dp(2), dp(10));
        logoRow.setClickable(true);
        logoRow.setOnClickListener(v -> {
            dialog.dismiss();
            startActivity(new Intent(this, ContactActivity.class));
        });
        logoRow.addView(new Ui.DotAView(this, true),
                new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout logoTexts = new LinearLayout(this);
        logoTexts.setOrientation(LinearLayout.VERTICAL);
        logoTexts.setPadding(dp(12), 0, dp(12), 0);
        logoTexts.addView(text("AvanAva", 19, Ui.TEXT, true));
        logoTexts.addView(text(L.s(this, "by_avan"), 13, Ui.MUTED, false));
        logoRow.addView(logoTexts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        logoRow.addView(text(L.chevron(this), 20, Ui.MUTED, false));
        root.addView(logoRow);

        // LANGUAGE group
        root.addView(groupLabel(L.s(this, "group_language")));
        LinearLayout langGroup = groupBox();
        langGroup.addView(valueRow(L.s(this, "app_language"),
                L.fa(this) ? "فارسی" : "English",
                v -> { dialog.dismiss(); showAppLanguagePicker(); }));
        langGroup.addView(groupHairline());
        settingsDictValue = valueRowValue(langGroup,
                L.s(this, "dictation_language"),
                L.dictLabel(this, currentLang),
                v -> { dialog.dismiss(); showLanguagePicker(); });
        root.addView(langGroup);

        // DICTATION group
        root.addView(groupLabel(L.s(this, "group_dictation")));
        LinearLayout dictGroup = groupBox();
        Switch liveSwitch = Ui.blueSwitch(this);
        liveSwitch.setChecked(Prefs.liveTyping(this));
        liveSwitch.setOnCheckedChangeListener((btn, checked) ->
                Prefs.setLiveTyping(this, checked));
        dictGroup.addView(toggleRow(L.s(this, "live_typing"),
                L.s(this, "live_typing_sub"), liveSwitch));
        dictGroup.addView(groupHairline());
        settingsFloatingSwitch = Ui.blueSwitch(this);
        suppressSettingsSwitch = true;
        try {
            settingsFloatingSwitch.setChecked(Prefs.floatingOn(this)
                    && Settings.canDrawOverlays(this));
        } catch (Throwable t) { CrashLog.recordCaught("settings switch init", t); }
        suppressSettingsSwitch = false;
        settingsFloatingSwitch.setOnCheckedChangeListener((btn, checked) -> {
            if (suppressSettingsSwitch) return;
            if (checked) turnFloatingOn(); else turnFloatingOff();
            refreshFloatingSwitch();
            refreshSetupStates();
        });
        dictGroup.addView(toggleRow(L.s(this, "floating_button"),
                L.s(this, "floating_sub"), settingsFloatingSwitch));
        root.addView(dictGroup);

        // SETUP group
        root.addView(groupLabel(L.s(this, "group_setup")));
        LinearLayout setupGroup = groupBox();
        micState = setupRowIn(setupGroup, L.s(this, "microphone"), v -> {
            pendingMicStart = false;
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
            else toast(L.s(this, "mic_already"));
        });
        setupGroup.addView(groupHairline());
        overlayState = setupRowIn(setupGroup, L.s(this, "overlay_perm"), v -> {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } else toast(L.s(this, "overlay_already"));
        });
        setupGroup.addView(groupHairline());
        a11yState = setupRowIn(setupGroup, L.s(this, "a11y_perm"), v -> {
            if (!Prefs.accessibilityEnabled(this)) {
                toast(L.s(this, "a11y_find"));
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } else toast(L.s(this, "a11y_already"));
        });
        setupGroup.addView(groupHairline());
        LinearLayout clearRow = new LinearLayout(this);
        clearRow.setOrientation(LinearLayout.HORIZONTAL);
        clearRow.setGravity(Gravity.CENTER_VERTICAL);
        clearRow.setPadding(dp(16), dp(12), dp(16), dp(12));
        clearRow.setClickable(true);
        clearRow.addView(text(L.s(this, "clear_transcript"), 15, Ui.RED, false),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        clearRow.setOnClickListener(v -> {
            clearTranscript();
            dialog.dismiss();
        });
        setupGroup.addView(clearRow);
        root.addView(setupGroup);

        TextView hint = text(L.s(this, "settings_hint"), 12, Ui.MUTED, false);
        hint.setPadding(dp(2), dp(10), dp(2), dp(4));
        root.addView(hint);

        TextView footer = text(L.s(this, "version_footer"), 12, Ui.MUTED, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(8), 0, dp(2));
        root.addView(footer);

        ScrollView sc = new ScrollView(this);
        sc.addView(root);
        dialog.setContentView(sc);
        showSheet(dialog);
        refreshSetupStates();
    }

    private TextView groupLabel(String label) {
        TextView t = text(label, 11, Ui.MUTED, true);
        t.setLetterSpacing(0.14f);
        t.setPadding(dp(4), dp(14), dp(4), dp(6));
        return t;
    }

    private LinearLayout groupBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.surfaceBg(this, 16));
        return box;
    }

    private View groupHairline() {
        View v = hairline();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        p.leftMargin = dp(16);
        p.rightMargin = dp(16);
        v.setLayoutParams(p);
        return v;
    }

    private LinearLayout valueRow(String label, String value,
                                  View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setClickable(true);
        row.setOnClickListener(onClick);
        row.addView(text(label, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView val = text(value, 14, Ui.MUTED, false);
        val.setTag("value");
        row.addView(val);
        TextView chev = text(L.chevron(this), 18, Ui.MUTED, false);
        chev.setPadding(dp(6), 0, dp(6), 0);
        row.addView(chev);
        return row;
    }

    /** Adds a value row to a group and returns its value TextView. */
    private TextView valueRowValue(LinearLayout group, String label, String value,
                                   View.OnClickListener onClick) {
        LinearLayout row = valueRow(label, value, onClick);
        group.addView(row);
        return (TextView) row.findViewWithTag("value");
    }

    private LinearLayout toggleRow(String label, String sub, Switch sw) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(12), dp(10));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 15, Ui.TEXT, false));
        texts.addView(text(sub, 12, Ui.MUTED, false));
        row.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(sw);
        return row;
    }

    private TextView setupRowIn(LinearLayout group, String label,
                                View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setClickable(true);
        row.setOnClickListener(onClick);
        row.addView(text(label, 15, Ui.TEXT, false),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView state = text("…", 13, Ui.MUTED, true);
        row.addView(state);
        group.addView(row);
        return state;
    }

    /** App-language picker: English / فارسی (full UI + RTL flip). */
    private void showAppLanguagePicker() {
        Dialog dialog = sheetDialog();
        LinearLayout root = sheetRoot();
        root.addView(text(L.s(this, "app_language"), 20, Ui.TEXT, true));
        String[][] options = {{"English", Prefs.APP_EN}, {"فارسی", Prefs.APP_FA}};
        for (int i = 0; i < options.length; i++) {
            final String code = options[i][1];
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(15), dp(4), dp(15));
            row.setClickable(true);
            TextView name = text(options[i][0], 17, Ui.TEXT, false);
            if (Prefs.APP_FA.equals(code)) name.setTypeface(faFont);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (code.equals(Prefs.appLanguage(this)))
                row.addView(text("✓", 18, Ui.BLUE, true));
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (!code.equals(Prefs.appLanguage(this))) {
                    Prefs.setAppLanguage(this, code);
                    recreate();
                }
            });
            root.addView(row);
            if (i == 0) root.addView(hairline());
        }
        dialog.setContentView(root);
        showSheet(dialog);
    }

    private Dialog sheetDialog() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dialog;
    }

    private LinearLayout sheetRoot() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(L.layoutDir(this));
        root.setPadding(dp(20), dp(20), dp(20), dp(18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Ui.BG);
        bg.setCornerRadius(dp(24));
        bg.setStroke(dp(1), Ui.HAIRLINE);
        root.setBackground(bg);
        return root;
    }

    private void showSheet(Dialog dialog) {
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
            dialog.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.92),
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private void refreshFloatingSwitch() {
        if (floatingSwitch == null) return;
        suppressSwitch = true;
        floatingSwitch.setChecked(Prefs.floatingOn(this) && Settings.canDrawOverlays(this));
        suppressSwitch = false;
    }

    private void refreshSetupStates() {
        if (micState == null) return;
        setState(micState, checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED);
        setState(overlayState, Settings.canDrawOverlays(this));
        setState(a11yState, Prefs.accessibilityEnabled(this));
        if (settingsFloatingSwitch != null) {
            suppressSettingsSwitch = true;
            settingsFloatingSwitch.setChecked(Prefs.floatingOn(this)
                    && Settings.canDrawOverlays(this));
            suppressSettingsSwitch = false;
        }
    }

    private void setState(TextView v, boolean done) {
        v.setText(L.s(this, done ? "done" : "tap_allow"));
        v.setTextColor(done ? Ui.GREEN : Ui.BLUE);
    }

    private void showLastCrash() {
        String crash = CrashLog.read(this);
        if (crash.isEmpty()) {
            toast(L.s(this, "no_crash"));
            return;
        }
        Dialog dialog = sheetDialog();
        LinearLayout root = sheetRoot();
        root.addView(text(L.s(this, "crash_title"), 20, Ui.TEXT, true));
        TextView hint = text(L.s(this, "crash_hint"), 12, Ui.MUTED, false);
        hint.setPadding(0, dp(4), 0, dp(10));
        root.addView(hint);
        TextView body = new TextView(this);
        body.setText(crash);
        body.setTextSize(11);
        body.setTextColor(Ui.TEXT);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextIsSelectable(true);
        ScrollView sc = new ScrollView(this);
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(320)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        Button copy = Ui.pillButton(this, L.s(this, "copy_crash"), 14);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("AvanAva crash", crash));
            toast(L.s(this, "crash_copied"));
        });
        Button clear = Ui.pillButton(this, L.s(this, "clear"), 14);
        clear.setTextColor(Ui.RED);
        clear.setOnClickListener(v -> {
            CrashLog.clear(this);
            dialog.dismiss();
        });
        Button close = Ui.pillButton(this, L.s(this, "close"), 14);
        close.setOnClickListener(v -> dialog.dismiss());
        for (Button btn : new Button[]{copy, clear, close}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1f);
            p.leftMargin = dp(4); p.rightMargin = dp(4);
            row.addView(btn, p);
        }
        root.addView(row);
        dialog.setContentView(root);
        showSheet(dialog);
    }

    private void turnFloatingOn() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            toast(L.s(this, "allow_mic_first"));
            refreshFloatingSwitch();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toast(L.s(this, "allow_overlay_first"));
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            refreshFloatingSwitch();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
        Intent i = new Intent(this, OverlayService.class)
                .setAction(OverlayService.ACTION_SHOW);
        try {
            startForegroundService(i);
        } catch (Throwable t) {
            CrashLog.recordCaught("startForegroundService", t);
            toast(String.format(L.s(this, "floating_failed"),
                    t.getClass().getSimpleName()));
            refreshFloatingSwitch();
            return;
        }
        Prefs.setFloatingOn(this, true);
        toast(L.s(this, "floating_on"));
    }

    private void turnFloatingOff() {
        Prefs.setFloatingOn(this, false);
        stopService(new Intent(this, OverlayService.class));
    }

    private void clearTranscript() {
        if (recording) return;
        committedText.setLength(0);
        committedWords = 0;
        sessionTail = "";
        sessionWords = 0;
        result.setText(placeholder());
        timer.setText(L.num(this, "00:00") + " · " + L.s(this, "on_device"));
        updateWordCount();
    }

    private void showCopiedCapsule() {
        ui.post(() -> {
            capsule.setVisibility(View.VISIBLE);
            capsule.animate().cancel();
            capsule.setAlpha(0f);
            capsule.setTranslationY(dp(12));
            capsule.animate().alpha(1f).translationY(0).setDuration(220)
                    .withEndAction(() -> capsule.animate().alpha(0f)
                            .setStartDelay(1400).setDuration(350)
                            .withEndAction(() -> capsule.setVisibility(View.INVISIBLE))
                            .start())
                    .start();
        });
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        return Ui.text(this, s, sp, color, bold);
    }

    int dp(int v) { return Ui.dp(this, v); }

    private void updateWordCount() {
        int n = committedWords + sessionWords;
        wordCount.setText(L.num(this, String.valueOf(n)) + " "
                + L.s(this, n == 1 ? "word" : "words"));
    }

    /** Render only a bounded tail; the full text is kept for copy/share. */
    private void renderTail() {
        String shown;
        int committedLen = committedText.length();
        if (sessionTail.isEmpty()) {
            int from = Math.max(0, committedLen - RENDER_TAIL_CHARS);
            shown = (from > 0 ? "…" : "") + committedText.substring(from).trim();
        } else if (committedLen == 0) {
            shown = sessionTail;
        } else {
            int headLen = Math.max(0, RENDER_TAIL_CHARS - sessionTail.length() - 1);
            int from = Math.max(0, committedLen - headLen);
            String head = (from > 0 ? "…" : "") + committedText.substring(from).trim();
            shown = head + " " + sessionTail;
        }
        String display = shown.isEmpty() ? placeholder() : shown;
        if (!display.equals(lastRendered)) {
            lastRendered = display;
            result.setText(display);
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        }
        updateWordCount();
    }

    private String currentText() {
        return committedText.toString().trim();
    }

    // ---- recording (shared engine) ----
    private void toggleRecording() {
        if (recording) {
            AsrEngine.get().stop();
            recording = false;
            micBtn.setRecording(false);
            micLabel.setText(L.s(this, "tap_record"));
            micSub.setText(L.s(this, "finishing"));
        } else if (AsrEngine.get().isBusy()) {
            toast(L.s(this, "already_recording_float"));
        } else if (!modelReadyUi) {
            toast(L.s(this, "preparing"));
            prepareModel(currentLang);
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) startRecording();
        else {
            pendingMicStart = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        boolean granted = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
        if (code == REQ_AUDIO) {
            refreshSetupStates();
            if (granted && pendingMicStart) {
                pendingMicStart = false;
                startRecording();
            } else if (!granted) {
                pendingMicStart = false;
                Toast.makeText(this, L.s(this, "mic_needed"),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void startRecording() {
        if (!AsrEngine.get().isReadyFor(currentLang) || recording) return;
        sessionTail = "";
        sessionWords = 0;
        boolean started = AsrEngine.get().start(engineListener, currentLang);
        if (!started) {
            toast(L.s(this, "busy_moment"));
            return;
        }
        recording = true;
        recordStartMs = System.currentTimeMillis();
        micBtn.setRecording(true);
        micLabel.setText(L.s(this, "tap_stop"));
        micSub.setText(L.s(this, "recording_speak"));
        waveform.setVisibility(View.VISIBLE);
        ui.post(timerTick);
    }

    private final AsrEngine.Listener engineListener = new AsrEngine.Listener() {
        @Override public void onPartialTail(String tail, int words) {
            sessionTail = tail;
            sessionWords = words;
            renderTail();
        }

        @Override public void onAmplitude(float amp) {
            if (recording) waveform.push(amp);
        }

        @Override public void onFinished(String text, int words) {
            recording = false;
            micBtn.setRecording(false);
            micLabel.setText(L.s(MainActivity.this, "tap_record"));
            micSub.setText(L.s(MainActivity.this, "voice_stays"));
            waveform.idle();
            waveform.setVisibility(View.GONE);
            sessionTail = "";
            sessionWords = 0;
            if (text != null && !text.isEmpty()) {
                if (committedText.length() > 0) committedText.append(' ');
                committedText.append(text);
                committedWords += words;
                HistoryStore.save(MainActivity.this, currentText());
                // Auto-copy only the newly recorded part (v1.2 behavior).
                copyText(text, false);
            }
            renderTail();
        }

        @Override public void onError(String message) {
            recording = false;
            micBtn.setRecording(false);
            micLabel.setText(L.s(MainActivity.this, "tap_record"));
            micSub.setText(String.format(L.s(MainActivity.this, "error"), message));
            micSub.setTextColor(Ui.RED);
            waveform.idle();
            waveform.setVisibility(View.GONE);
        }
    };

    private void copyText(String t, boolean manual) {
        if (t == null || t.isEmpty()) {
            if (manual) toast(L.s(this, "nothing_copy"));
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("AvanAva", t));
        showCopiedCapsule();
    }

    private void shareText() {
        String t = currentText();
        if (t.isEmpty()) { toast(L.s(this, "nothing_share")); return; }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, t);
        startActivity(Intent.createChooser(i, L.s(this, "share_title")));
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---- history (async, capped) ----
    private void showHistory() {
        HistoryStore.load(this, entries -> {
            Dialog dialog = sheetDialog();
            LinearLayout root = sheetRoot();
            root.addView(text(L.s(this, "history"), 22, Ui.TEXT, true));
            TextView hint = text(L.s(this, "history_hint"), 13, Ui.MUTED, false);
            hint.setPadding(0, dp(4), 0, dp(14));
            root.addView(hint);

            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy/MM/dd · HH:mm", Locale.US);
            if (entries.isEmpty()) {
                TextView empty = text(L.s(this, "history_empty"), 16, Ui.MUTED, false);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(0, dp(30), 0, dp(30));
                list.addView(empty);
            }
            for (HistoryStore.Entry entry : entries) {
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(dp(16), dp(14), dp(16), dp(14));
                item.setBackground(Ui.surfaceBg(this, 16));
                item.addView(text(fmt.format(new Date(entry.timeMs)), 12, Ui.MUTED, false));
                TextView body = new TextView(this);
                body.setText(TextLogic.tail(entry.text, 600));
                body.setTextSize(16);
                body.setTextColor(Ui.TEXT);
                boolean rtl = TextLogic.isRtlText(entry.text);
                body.setTypeface(rtl ? faFont : Ui.uiFont(this, false));
                body.setTextDirection(rtl ? View.TEXT_DIRECTION_RTL
                        : View.TEXT_DIRECTION_LTR);
                body.setGravity(Gravity.START);
                body.setLineSpacing(0, 1.5f);
                body.setMaxLines(4);
                body.setEllipsize(android.text.TextUtils.TruncateAt.END);
                item.addView(body);
                item.setOnClickListener(v -> {
                    if (recording) return;
                    committedText.setLength(0);
                    committedText.append(entry.text);
                    committedWords = TextLogic.countWords(entry.text);
                    sessionTail = "";
                    sessionWords = 0;
                    renderTail();
                    dialog.dismiss();
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                p.bottomMargin = dp(10);
                list.addView(item, p);
            }
            ScrollView sc = new ScrollView(this);
            sc.addView(list);
            root.addView(sc, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(380)));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(12), 0, 0);
            Button close = Ui.pillButton(this, L.s(this, "close"), 15);
            close.setOnClickListener(v -> dialog.dismiss());
            Button clearAll = Ui.pillButton(this, L.s(this, "clear_history"), 15);
            clearAll.setTextColor(Ui.RED);
            clearAll.setOnClickListener(v -> {
                HistoryStore.clear(this);
                dialog.dismiss();
                toast(L.s(this, "history_cleared"));
            });
            LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, dp(52), 1f);
            p1.rightMargin = dp(5);
            LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(52), 1f);
            p2.leftMargin = dp(5);
            row.addView(close, p1);
            row.addView(clearAll, p2);
            root.addView(row);

            dialog.setContentView(root);
            showSheet(dialog);
        });
    }

    @Override protected void onDestroy() {
        if (recording) AsrEngine.get().cancel();
        super.onDestroy();
    }
}
