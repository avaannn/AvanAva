package com.avan.tinyasrfa;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.text.TextUtils;

/** Shared preferences + permission-state helpers. */
final class Prefs {
    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("avanava", Context.MODE_PRIVATE);
    }

    static boolean floatingOn(Context c) {
        try { return sp(c).getBoolean("floating_on", false); }
        catch (Throwable t) { return false; }
    }
    static void setFloatingOn(Context c, boolean on) {
        sp(c).edit().putBoolean("floating_on", on).apply();
    }

    /** Dictation language: "fa" (default) or "en". */
    static String language(Context c) {
        try {
            return TextLogic.normalizeLang(sp(c).getString("language", TextLogic.LANG_FA));
        } catch (Throwable t) { return TextLogic.LANG_FA; }
    }
    static void setLanguage(Context c, String lang) {
        sp(c).edit().putString("language", TextLogic.normalizeLang(lang)).apply();
    }

    static final String APP_EN = "en";
    static final String APP_FA = "fa";

    /** App (UI) language: "en" (default) or "fa"; separate from dictation. */
    static String appLanguage(Context c) {
        try {
            return APP_FA.equals(sp(c).getString("app_language", APP_EN))
                    ? APP_FA : APP_EN;
        } catch (Throwable t) { return APP_EN; }
    }
    static void setAppLanguage(Context c, String lang) {
        sp(c).edit().putString("app_language",
                APP_FA.equals(lang) ? APP_FA : APP_EN).apply();
    }

    /** Live committed typing into the focused field (default on). */
    static boolean liveTyping(Context c) {
        try { return sp(c).getBoolean("live_typing", true); }
        catch (Throwable t) { return true; }
    }
    static void setLiveTyping(Context c, boolean on) {
        sp(c).edit().putBoolean("live_typing", on).apply();
    }

    static int floatX(Context c) { try { return sp(c).getInt("float_x", -1); } catch (Throwable t) { return -1; } }
    static int floatY(Context c) { try { return sp(c).getInt("float_y", -1); } catch (Throwable t) { return -1; } }
    static void setFloatPos(Context c, int x, int y) {
        sp(c).edit().putInt("float_x", x).putInt("float_y", y).apply();
    }

    /** Is our narrow Accessibility service enabled in system settings? */
    static boolean accessibilityEnabled(Context c) {
        String enabled = Settings.Secure.getString(
                c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        ComponentName ours = new ComponentName(c, InsertService.class);
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabled);
        while (splitter.hasNext()) {
            ComponentName cn = ComponentName.unflattenFromString(splitter.next());
            if (ours.equals(cn)) return true;
        }
        return false;
    }
}
