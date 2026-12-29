package com.avan.tinyasrfa;

import android.content.Context;
import android.view.View;

import java.util.HashMap;
import java.util.Map;

/**
 * App-language strings (v1.5): English / فارسی, separate from the
 * dictation language. Persian uses Vazirmatn (see Ui) and RTL layout.
 * Keys map to {English, Persian}; missing keys fall back to the key.
 */
final class L {
    private L() {}

    static boolean fa(Context c) {
        return Prefs.APP_FA.equals(Prefs.appLanguage(c));
    }

    static int layoutDir(Context c) {
        return fa(c) ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR;
    }

    static String chevron(Context c) { return fa(c) ? "‹" : "›"; }

    /** Localize digits in a number/time string for Persian UI. */
    static String num(Context c, String s) {
        if (!fa(c) || s == null) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            b.append(ch >= '0' && ch <= '9' ? (char) ('۰' + ch - '0') : ch);
        }
        return b.toString();
    }

    /** Dictation-language label in the current app language. */
    static String dictLabel(Context c, String lang) {
        if (TextLogic.LANG_EN.equals(TextLogic.normalizeLang(lang)))
            return fa(c) ? "انگلیسی" : "English";
        return fa(c) ? "فارسی" : "Farsi / Persian";
    }

    static String s(Context c, String key) {
        String[] pair = STRINGS.get(key);
        if (pair == null) return key;
        return fa(c) ? pair[1] : pair[0];
    }

    private static final Map<String, String[]> STRINGS = new HashMap<>();
    private static void put(String k, String en, String fa) {
        STRINGS.put(k, new String[]{en, fa});
    }

    static {
        // Home
        put("language", "LANGUAGE", "زبان گفتار");
        put("on_device", "On-device", "روی دستگاه");
        put("words", "words", "واژه");
        put("word", "word", "واژه");
        put("tap_record", "Tap to record", "برای ضبط ضربه بزنید");
        put("tap_stop", "Tap to stop", "برای توقف ضربه بزنید");
        put("voice_stays", "Your voice stays on this device",
                "صدای شما روی همین دستگاه می‌ماند");
        put("preparing_model", "Preparing %s model…", "در حال آماده‌سازی مدل %s…");
        put("model_error", "Model error: %s", "خطای مدل: %s");
        put("finishing", "Finishing…", "در حال پایان…");
        put("recording_speak", "Recording… speak now", "در حال ضبط… صحبت کنید");
        put("error", "Error: %s", "خطا: %s");
        put("history", "History", "تاریخچه");
        put("copy", "Copy", "کپی");
        put("share", "Share", "اشتراک‌گذاری");
        put("floating_button", "Floating button", "دکمهٔ شناور");
        put("floating_sub", "Show quick record overlay",
                "نمایش دکمهٔ ضبط سریع روی برنامه‌ها");
        put("copied", "Copied", "کپی شد");
        put("placeholder_fa", "Your Persian transcription will appear here.",
                "متن فارسی شما اینجا نمایش داده می‌شود.");
        put("placeholder_en", "Your English transcription will appear here.",
                "متن انگلیسی شما اینجا نمایش داده می‌شود.");
        put("settings", "Settings", "تنظیمات");
        put("nothing_copy", "Nothing to copy yet.", "هنوز چیزی برای کپی نیست.");
        put("nothing_share", "Nothing to share yet.",
                "هنوز چیزی برای اشتراک‌گذاری نیست.");
        put("share_title", "Share transcription", "اشتراک‌گذاری متن");
        put("already_recording_float", "Already recording with the floating button.",
                "ضبط با دکمهٔ شناور در حال انجام است.");
        put("preparing", "Preparing model…", "در حال آماده‌سازی مدل…");
        put("busy_moment", "Busy — try again in a moment.",
                "مشغول است — لحظه‌ای دیگر دوباره تلاش کنید.");
        put("mic_needed", "Microphone permission is needed to record.",
                "برای ضبط، اجازهٔ دسترسی به میکروفون لازم است.");
        put("finish_first", "Finish recording first, then switch language.",
                "اول ضبط را تمام کنید، بعد زبان را عوض کنید.");

        // Language picker
        put("dictation_language", "Dictation language", "زبان گفتار");
        put("picker_hint", "Both models are on this device. "
                + "Long-press the floating button to switch.",
                "هر دو مدل روی همین دستگاه هستند. "
                + "برای تعویض زبان، دکمهٔ شناور را نگه دارید.");

        // Settings (T1)
        put("by_avan", "by Avan Samani", "ساختهٔ آوان سامانی");
        put("group_language", "LANGUAGE", "زبان");
        put("group_dictation", "DICTATION", "گفتار");
        put("group_setup", "SETUP", "راه‌اندازی");
        put("app_language", "App language", "زبان برنامه");
        put("live_typing", "Live typing", "تایپ زنده");
        put("live_typing_sub", "Type words into the app as you speak",
                "واژه‌ها هم‌زمان با صحبت شما در برنامه تایپ می‌شوند");
        put("microphone", "Microphone", "میکروفون");
        put("overlay_perm", "Display over other apps", "نمایش روی برنامه‌های دیگر");
        put("a11y_perm", "Accessibility (types into apps)",
                "دسترسی‌پذیری (تایپ در برنامه‌ها)");
        put("clear_transcript", "Clear transcript", "پاک کردن متن");
        put("done", "Done", "انجام شد");
        put("tap_allow", "Tap to allow", "برای اجازه ضربه بزنید");
        put("close", "Close", "بستن");
        put("settings_hint", "Drag the floating button to the ✕ at the bottom "
                + "to hide it. Accessibility is used only to type into the "
                + "focused text field — nothing is read, logged, or sent anywhere.",
                "برای پنهان کردن دکمهٔ شناور، آن را به ✕ پایین صفحه بکشید. "
                + "دسترسی‌پذیری فقط برای تایپ در کادر متنی فعال به کار می‌رود؛ "
                + "هیچ چیزی خوانده، ثبت یا ارسال نمی‌شود.");
        put("version_footer", "Avan Samani · Version 1.6",
                "آوان سامانی · نسخهٔ ۱.۵");
        put("mic_already", "Microphone is already allowed.",
                "دسترسی به میکروفون از قبل مجاز است.");
        put("overlay_already", "Display over other apps is already allowed.",
                "نمایش روی برنامه‌های دیگر از قبل مجاز است.");
        put("a11y_already", "Accessibility is already on.",
                "دسترسی‌پذیری از قبل روشن است.");
        put("a11y_find", "Find AvanAva in the list and turn it on.",
                "آوان‌آوا را در فهرست پیدا کنید و روشنش کنید.");
        put("allow_mic_first", "Allow the microphone first (⋯ Settings).",
                "اول اجازهٔ میکروفون را بدهید (⋯ تنظیمات).");
        put("allow_overlay_first", "Allow display over other apps first (⋯ Settings).",
                "اول اجازهٔ نمایش روی برنامه‌های دیگر را بدهید (⋯ تنظیمات).");
        put("floating_failed", "Could not start the floating button: %s",
                "دکمهٔ شناور راه نیفتاد: %s");
        put("floating_on", "Floating button on — look for the Dot A.",
                "دکمهٔ شناور روشن شد — دنبال نشان A بگردید.");

        // History
        put("history_hint", "Tap an entry to load it on the main screen.",
                "برای نمایش هر مورد در صفحهٔ اصلی، روی آن ضربه بزنید.");
        put("history_empty", "Nothing saved yet.", "هنوز چیزی ذخیره نشده است.");
        put("clear_history", "Clear history", "پاک کردن تاریخچه");
        put("history_cleared", "History cleared.", "تاریخچه پاک شد.");

        // Safe mode / crash (internal capture kept; no Settings row in v1.5)
        put("safe_mode", "Something went wrong while starting. "
                + "Your transcriptions and settings are safe.",
                "هنگام شروع مشکلی پیش آمد. متن‌ها و تنظیمات شما محفوظ‌اند.");
        put("try_again", "Try again", "تلاش دوباره");
        put("last_crash", "Last crash — tap to view/copy",
                "آخرین خطا — برای دیدن/کپی ضربه بزنید");
        put("no_crash", "No crash recorded.", "خطایی ثبت نشده است.");
        put("crash_title", "Last crash", "آخرین خطا");
        put("crash_hint", "Copy this and send it to Muse so the exact "
                + "failure can be fixed.",
                "این را کپی کنید و برای میوز بفرستید تا دقیقاً همان خطا رفع شود.");
        put("copy_crash", "Copy crash", "کپی خطا");
        put("clear", "Clear", "پاک کردن");
        put("crash_copied", "Crash copied — paste it to Muse.",
                "خطا کپی شد — آن را برای میوز بفرستید.");

        // Contact
        put("back", "‹  Back", "بازگشت  ›");
        put("bio", "PhD in TEFL. I teach machines to listen in Persian and "
                + "students to think in two languages. Both are harder than they look.",
                "دکترای آموزش زبان انگلیسی. به ماشین‌ها یاد می‌دهم فارسی بشنوند و به "
                + "دانشجوها یاد می‌دهم با دو زبان فکر کنند. هر دو از آنچه به نظر می‌رسند سخت‌ترند.");
        put("email", "Email", "ایمیل");
        put("instagram", "Instagram", "اینستاگرام");
        put("whatsapp", "WhatsApp", "واتس‌اپ");
        put("telegram", "Telegram", "تلگرام");
        put("copied_value", "Copied: %s", "کپی شد: %s");

        // Overlay / pill / capsules
        put("notif_title", "AvanAva floating button is on",
                "دکمهٔ شناور آوان‌آوا روشن است");
        put("notif_text", "Tap the button over any app to dictate. "
                + "Long-press switches Farsi / English.",
                "روی هر برنامه‌ای دکمه را بزنید و صحبت کنید. "
                + "نگه داشتن دکمه، زبان فارسی/انگلیسی را عوض می‌کند.");
        put("notif_channel", "Floating button", "دکمهٔ شناور");
        put("notif_channel_desc", "Shown while the AvanAva floating button is on",
                "هنگام روشن بودن دکمهٔ شناور آوان‌آوا نمایش داده می‌شود");
        put("hide", "Hide", "پنهان کردن");
        put("stop", "■ Stop", "■ توقف");
        put("cancel", "Cancel", "لغو");
        put("cancelling", "Cancelling…", "در حال لغو…");
        put("cancelled", "Cancelled", "لغو شد");
        put("cancelled_left", "Cancelled — live text left in place",
                "لغو شد — متن زنده سر جایش ماند");
        put("inserted", "Inserted", "درج شد");
        put("undo", "Undo", "بازگردانی");
        put("undoing", "Undoing…", "در حال بازگردانی…");
        put("undone", "Undone", "بازگردانده شد");
        put("undo_unavailable", "Undo unavailable", "بازگردانی ممکن نیست");
        put("nothing_heard", "Nothing heard", "چیزی شنیده نشد");
        put("inserting", "Inserting…", "در حال درج…");
        put("inserting_pct", "Inserting… %s%%", "در حال درج… ٪%s");
        put("stopped_rest_copied", "Stopped — rest copied",
                "متوقف شد — بقیه کپی شد");
        put("copy_again", "Copy again", "کپی دوباره");
        put("undo_insert", "Undo insert", "بازگردانی درج");
        put("allow_mic_app", "Allow microphone in AvanAva first",
                "اول در آوان‌آوا اجازهٔ میکروفون را بدهید");
        put("already_recording_app", "Already recording in AvanAva",
                "ضبط در آوان‌آوا در حال انجام است");
        put("busy_try", "Busy — try again in a moment",
                "مشغول است — لحظه‌ای دیگر دوباره تلاش کنید");
        put("live_paused", "Live typing paused — text will be copied at stop.",
                "تایپ زنده متوقف شد — متن هنگام توقف کپی می‌شود.");
        put("slow_cpu", "Slow phone — live typing off, text inserts at stop.",
                "گوشی کند است — تایپ زنده خاموش شد، متن هنگام توقف درج می‌شود.");
        put("final_copied_note", "Final text copied — live text left as typed.",
                "متن نهایی کپی شد — متن زنده همان‌طور که تایپ شده ماند.");
        put("part_typed_note", "Part typed live; full text copied — paste to continue.",
                "بخشی زنده تایپ شد؛ متن کامل کپی شد — برای ادامه جای‌گذاری کنید.");
        put("a11y_note", "Turn on AvanAva in Accessibility settings to type "
                + "directly into apps.",
                "برای تایپ مستقیم در برنامه‌ها، آوان‌آوا را در تنظیمات "
                + "دسترسی‌پذیری روشن کنید.");
        put("paste_note", "%s Paste it where you need it.",
                "%s آن را هرجا لازم است جای‌گذاری کنید.");
        put("copied_paste", "Copied — paste it where you need it",
                "کپی شد — هرجا لازم است جای‌گذاری کنید");
        put("part_inserted_note", "Part inserted; the rest is copied — paste to continue.",
                "بخشی درج شد؛ بقیه کپی شد — برای ادامه جای‌گذاری کنید.");
        put("error_copied", "Error: %s — text copied",
                "خطا: %s — متن کپی شد");
        put("error_recorder", "Error showing recorder",
                "خطا در نمایش ضبط‌کننده");

        // InsertService failure reasons
        put("no_field", "No text field is focused.",
                "هیچ کادر متنی فعالی انتخاب نشده است.");
        put("app_refused", "The app refused the text.",
                "برنامه متن را نپذیرفت.");
        put("nothing_undo", "Nothing to undo.", "چیزی برای بازگردانی نیست.");
        put("undo_same_app", "Open the same app and tap its text field, then undo.",
                "همان برنامه را باز کنید، روی کادر متنش ضربه بزنید، بعد بازگردانی کنید.");
        put("undo_edited", "The text was edited, so undo was stopped.",
                "متن ویرایش شده بود، پس بازگردانی متوقف شد.");
        put("app_refused_undo", "The app refused undo.",
                "برنامه بازگردانی را نپذیرفت.");
    }
}
