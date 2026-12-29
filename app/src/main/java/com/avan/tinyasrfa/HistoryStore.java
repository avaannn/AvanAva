package com.avan.tinyasrfa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Transcription history with all file I/O off the UI thread and hard caps,
 * so a very long dictation cannot bloat the history file or stall the UI.
 */
final class HistoryStore {
    static class Entry {
        final long timeMs;
        final String text;
        Entry(long t, String text) { this.timeMs = t; this.text = text; }
    }

    private static final int MAX_ENTRIES = 50;
    private static final int MAX_ENTRY_CHARS = 20_000;
    private static final int MAX_TOTAL_CHARS = 200_000;

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "history-io");
        t.setDaemon(true);
        return t;
    });
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static String lastSavedText = "";

    private HistoryStore() {}

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), "history.json");
    }

    static void save(Context ctx, String text) {
        if (text == null || text.isEmpty() || text.equals(lastSavedText)) return;
        lastSavedText = text;
        Context app = ctx.getApplicationContext();
        String capped = TextLogic.capEntry(text, MAX_ENTRY_CHARS);
        IO.execute(() -> {
            try {
                List<Entry> entries = readAll(app);
                entries.add(0, new Entry(System.currentTimeMillis(), capped));
                int[] lens = new int[entries.size()];
                for (int i = 0; i < entries.size(); i++) lens[i] = entries.get(i).text.length();
                int keep = TextLogic.historyKeepCount(lens, MAX_ENTRIES, MAX_TOTAL_CHARS);
                JSONArray out = new JSONArray();
                for (int i = 0; i < keep; i++) {
                    JSONObject o = new JSONObject();
                    o.put("t", entries.get(i).timeMs);
                    o.put("text", entries.get(i).text);
                    out.put(o);
                }
                Files.write(file(app).toPath(),
                        out.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {}
        });
    }

    static void load(Context ctx, Consumer<List<Entry>> callback) {
        Context app = ctx.getApplicationContext();
        IO.execute(() -> {
            List<Entry> entries = readAll(app);
            UI.post(() -> callback.accept(entries));
        });
    }

    static void clear(Context ctx) {
        Context app = ctx.getApplicationContext();
        lastSavedText = "";
        IO.execute(() -> {
            //noinspection ResultOfMethodCallIgnored
            file(app).delete();
        });
    }

    private static List<Entry> readAll(Context ctx) {
        List<Entry> out = new ArrayList<>();
        try {
            File f = file(ctx);
            if (!f.exists()) return out;
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            if (s.trim().isEmpty()) return out;
            JSONArray arr = new JSONArray(s);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                out.add(new Entry(o.optLong("t"), o.optString("text")));
            }
        } catch (Exception ignored) {}
        return out;
    }
}
