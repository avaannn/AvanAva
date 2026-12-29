package com.avan.tinyasrfa;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Lightweight crash capture so a failure on Avan's phone is reportable
 * without logcat: an uncaught-exception handler writes the last crash
 * (time, thread, stack trace, recent breadcrumbs) to app storage, and
 * breadcrumbs mark each stage of the floating-button tap path so even a
 * native crash leaves a trail. Surfaced in the main screen's Floating
 * Button card ("Last crash — tap to view/copy"). No new dependencies.
 */
final class CrashLog {
    private CrashLog() {}

    private static final String CRASH_FILE = "last_crash.txt";
    private static final String CRUMB_FILE = "breadcrumbs.txt";
    private static final int MAX_CRUMB_BYTES = 16 * 1024;
    private static final int MAX_CRASH_CHARS = 24 * 1024;
    private static volatile boolean installed = false;
    private static Context appCtx = null;

    /** Install the handler once per process. Safe to call from any component. */
    static synchronized void install(Context ctx) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (installed || appCtx == null) return;
        installed = true;
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try { writeCrash(thread, error); } catch (Throwable ignored) {}
            if (previous != null) previous.uncaughtException(thread, error);
            else {
                // No previous handler: mimic the platform default.
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(10);
            }
        });
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    /** Append a stage marker; small synchronous write so it survives a crash. */
    static void breadcrumb(String msg) {
        Context c = appCtx;
        if (c == null || msg == null) return;
        try {
            File f = new File(c.getFilesDir(), CRUMB_FILE);
            String line = stamp() + "  " + msg + "\n";
            if (f.exists() && f.length() > MAX_CRUMB_BYTES) {
                // Keep only the newest half.
                String old = new String(Files.readAllBytes(f.toPath()),
                        StandardCharsets.UTF_8);
                int cut = old.indexOf('\n', old.length() / 2);
                String kept = cut >= 0 ? old.substring(cut + 1) : "";
                Files.write(f.toPath(), (kept + line).getBytes(StandardCharsets.UTF_8));
            } else {
                try (FileOutputStream fos = new FileOutputStream(f, true)) {
                    fos.write(line.getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void writeCrash(Thread thread, Throwable error) throws Exception {
        Context c = appCtx;
        if (c == null) return;
        StringWriter sw = new StringWriter();
        error.printStackTrace(new PrintWriter(sw));
        StringBuilder sb = new StringBuilder();
        sb.append("AvanAva crash\n");
        sb.append("Time: ").append(stamp()).append('\n');
        sb.append("Thread: ").append(thread.getName()).append('\n');
        sb.append("Android: ").append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
        sb.append("Device: ").append(android.os.Build.MANUFACTURER)
                .append(' ').append(android.os.Build.MODEL).append("\n\n");
        sb.append(sw);
        String crumbs = readCrumbs(c);
        if (!crumbs.isEmpty()) {
            sb.append("\nRecent steps:\n").append(crumbs);
        }
        String text = sb.toString();
        if (text.length() > MAX_CRASH_CHARS) text = text.substring(0, MAX_CRASH_CHARS);
        Files.write(new File(c.getFilesDir(), CRASH_FILE).toPath(),
                text.getBytes(StandardCharsets.UTF_8));
    }

    /** Record a caught-but-serious failure the same way (tap path errors). */
    static void recordCaught(String where, Throwable error) {
        breadcrumb("caught error at " + where + ": " + error);
        try { writeCrash(Thread.currentThread(), error); } catch (Throwable ignored) {}
    }

    private static String readCrumbs(Context c) {
        try {
            File f = new File(c.getFilesDir(), CRUMB_FILE);
            if (!f.exists()) return "";
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Throwable e) {
            return "";
        }
    }

    /** Full last-crash text (crash + breadcrumbs), or "" if none recorded. */
    static String read(Context ctx) {
        try {
            File f = new File(ctx.getFilesDir(), CRASH_FILE);
            String crash = f.exists()
                    ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)
                    : "";
            String crumbs = readCrumbs(ctx);
            if (crash.isEmpty() && crumbs.isEmpty()) return "";
            if (crash.isEmpty())
                return "No Java crash recorded. Recent steps:\n" + crumbs;
            // writeCrash already appended the breadcrumbs at crash time.
            return crash;
        } catch (Throwable e) {
            return "";
        }
    }

    static boolean hasCrash(Context ctx) {
        try {
            return new File(ctx.getFilesDir(), CRASH_FILE).exists();
        } catch (Throwable e) {
            return false;
        }
    }

    static void clear(Context ctx) {
        try {
            //noinspection ResultOfMethodCallIgnored
            new File(ctx.getFilesDir(), CRASH_FILE).delete();
            //noinspection ResultOfMethodCallIgnored
            new File(ctx.getFilesDir(), CRUMB_FILE).delete();
        } catch (Throwable ignored) {}
    }
}
