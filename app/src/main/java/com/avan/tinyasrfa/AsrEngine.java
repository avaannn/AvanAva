package com.avan.tinyasrfa;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/**
 * Shared on-device ASR engine for MainActivity and the floating overlay.
 * One recording at a time. ALL native tinyasr calls (load/start/push/finish)
 * and the AudioRecord loop run on one dedicated thread ("asr-native"), so
 * native state is never touched concurrently or from shifting threads.
 * Long sessions are segmented at pauses (see TextLogic.shouldSegment) so
 * the native session and its finish pass stay bounded. Punctuation comes
 * from the model itself; nothing is added or stripped here.
 *
 * v1.3.1 hardening: no failure in the record loop may crash the process.
 * Every stage is guarded; failures surface via onError with state reset
 * (busy/recording cleared, native session finished exactly once,
 * AudioRecord released), and are recorded in CrashLog with breadcrumbs.
 */
final class AsrEngine {
    private static final boolean NATIVE_OK;
    private static final String NATIVE_ERROR;
    static {
        boolean ok = true; String err = null;
        try { System.loadLibrary("tinyasrfa"); }
        catch (Throwable t) { ok = false; err = t.toString(); }
        NATIVE_OK = ok; NATIVE_ERROR = err;
    }

    private static native String nativeLoad(String asrPath, String vadPath, String lang);
    private static native String nativeStart(String lang);
    private static native String nativePush(float[] pcm);
    private static native String nativeFinish();

    interface Listener {
        /** Throttled: tail of the session text so far (bounded size) + word count. */
        void onPartialTail(String tail, int sessionWords);
        /** ~10/s amplitude 0..1 for waveform drawing. */
        void onAmplitude(float amp);
        /** Recording finished normally with the full session text (may be empty). */
        void onFinished(String text, int sessionWords);
        void onError(String message);
        /** v1.4 live typing: full committed text so far + current partial.
         *  Posted promptly when committed text changes (commit/replace). */
        default void onCommitted(String committed, String partial) {}
        /** v1.4: current partial (still-changing) text, throttled. */
        default void onPartialText(String partial) {}
        /** v1.6: native ASR is falling behind real time on this CPU. */
        default void onSlowCpu() {}
    }

    private static final AsrEngine INSTANCE = new AsrEngine();
    static AsrEngine get() { return INSTANCE; }

    private final Handler ui = new Handler(Looper.getMainLooper());
    /** Single thread for model load + every recording session. */
    private final ExecutorService nativeThread = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "asr-native");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean modelReady = false;
    /** Language of the model currently loaded in RAM ("fa"/"en"), or null. */
    private volatile String loadedLang = null;
    /** Language the current/last recording session uses. */
    private volatile String sessionLang = TextLogic.LANG_FA;
    private volatile boolean modelLoading = false;
    private volatile boolean recording = false;
    /** True from start() until the worker fully exits (incl. finish),
     *  so a new session can never race the native session teardown. */
    private volatile boolean busy = false;
    private volatile boolean cancelRequested = false;
    private volatile String modelError = null;

    private AsrEngine() {}

    boolean isModelReady() { return modelReady; }
    boolean isReadyFor(String lang) {
        return modelReady && TextLogic.normalizeLang(lang).equals(loadedLang);
    }
    String loadedLang() { return loadedLang; }
    boolean isRecording() { return recording; }
    boolean isBusy() { return busy; }

    private static String shortMsg(Throwable t) {
        String m = t.getMessage();
        String s = t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m);
        return s.length() > 140 ? s.substring(0, 140) : s;
    }

    /** Post to the UI thread; a listener bug must never crash the process. */
    private void postSafe(String where, Runnable r) {
        ui.post(() -> {
            try { r.run(); }
            catch (Throwable t) { CrashLog.recordCaught(where, t); }
        });
    }

    /** Load the model for the saved dictation language. */
    void ensureModel(Context ctx, Runnable onReady,
                     java.util.function.Consumer<String> onError) {
        ensureModel(ctx, Prefs.language(ctx), onReady, onError);
    }

    /**
     * Load (or switch to) the bundled model for lang, extracting assets on
     * first run. Only one model is kept in RAM; switching unloads the old
     * one in native code. Never switches mid-recording: while busy this
     * reports an error instead, and the caller retries when idle. The load
     * itself is queued on the single native thread, so it can never race a
     * recording session's native calls.
     */
    void ensureModel(Context ctx, String lang, Runnable onReady,
                     java.util.function.Consumer<String> onError) {
        CrashLog.install(ctx);
        final String want = TextLogic.normalizeLang(lang);
        if (!NATIVE_OK) {
            CrashLog.breadcrumb("native library failed to load: " + NATIVE_ERROR);
            if (onError != null)
                postSafe("model-error", () -> onError.accept(
                        "Native library failed to load."));
            return;
        }
        if (isReadyFor(want)) { if (onReady != null) postSafe("model-ready", onReady); return; }
        if (busy) {
            if (onError != null)
                postSafe("model-error", () -> onError.accept("Recording in progress."));
            return;
        }
        if (modelError != null && want.equals(loadedLang)) {
            if (onError != null) postSafe("model-error", () -> onError.accept(modelError));
            return;
        }
        modelError = null;
        synchronized (this) {
            if (modelLoading) {
                // Wait (notified on load settle) instead of polling.
                new Thread(() -> {
                    synchronized (AsrEngine.this) {
                        while (modelLoading && !isReadyFor(want) && modelError == null) {
                            try { AsrEngine.this.wait(2000); }
                            catch (InterruptedException ignored) {}
                        }
                    }
                    if (isReadyFor(want) && onReady != null) postSafe("model-ready", onReady);
                    else if (modelError != null && onError != null)
                        postSafe("model-error", () -> onError.accept(modelError));
                    else if (!modelLoading) {
                        // A load for the other language finished first; retry.
                        ensureModel(ctx, want, onReady, onError);
                    }
                }, "model-wait").start();
                return;
            }
            modelLoading = true;
        }
        Context app = ctx.getApplicationContext();
        // Model load runs on the same single native thread as all sessions.
        nativeThread.execute(() -> {
            try {
                CrashLog.breadcrumb("model load start " + want);
                extractAsset(app, TextLogic.modelAsset(want),
                        TextLogic.modelFile(want));
                File asr = new File(app.getFilesDir(), TextLogic.modelFile(want));
                File vad = extractAsset(app, "silero_vad.onnx.gz", "silero_vad.onnx");
                modelReady = false;
                String err = nativeLoad(asr.getAbsolutePath(), vad.getAbsolutePath(), want);
                if (err == null || err.isEmpty()) {
                    loadedLang = want;
                    modelReady = true;
                    CrashLog.breadcrumb("model ready " + want);
                    if (onReady != null) postSafe("model-ready", onReady);
                    // Pre-extract the other language in the background so a
                    // later switch only pays the native load, not extraction.
                    String other = TextLogic.otherLang(want);
                    Thread pre = new Thread(() -> {
                        try {
                            extractAsset(app, TextLogic.modelAsset(other),
                                    TextLogic.modelFile(other));
                        } catch (Throwable t) {
                            CrashLog.breadcrumb("other model extract deferred: " + t);
                        }
                    }, "model-pre-extract");
                    pre.setDaemon(true);
                    pre.setPriority(Thread.MIN_PRIORITY);
                    pre.start();
                } else {
                    modelError = err;
                    CrashLog.breadcrumb("model load error: " + err);
                    if (onError != null) postSafe("model-error", () -> onError.accept(err));
                }
            } catch (Throwable t) {
                modelError = shortMsg(t);
                CrashLog.recordCaught("model load", t);
                if (onError != null)
                    postSafe("model-error", () -> onError.accept(modelError));
            } finally {
                synchronized (AsrEngine.this) {
                    modelLoading = false;
                    AsrEngine.this.notifyAll();
                }
            }
        });
    }

    private File extractAsset(Context ctx, String asset, String outName) throws Exception {
        File out = new File(ctx.getFilesDir(), outName);
        File done = new File(ctx.getFilesDir(), outName + ".ok");
        if (out.exists() && out.length() > 0 && done.exists()) {
            // .ok stores expected size (v1.6); older empty marker accepted
            // only if file is plausibly complete (>1MB for models/VAD).
            try {
                String marker = new String(java.nio.file.Files.readAllBytes(
                        done.toPath()), "UTF-8").trim();
                if (marker.isEmpty() ? out.length() > 1000000
                        : Long.parseLong(marker) == out.length()) return out;
            } catch (Throwable ignored) {}
            // Corrupt/truncated extraction: redo it cleanly.
            out.delete(); done.delete();
        }
        long usable = ctx.getFilesDir().getUsableSpace();
        if (usable > 0 && usable < 45L * 1024 * 1024 && !out.exists())
            throw new java.io.IOException("Not enough storage to unpack model.");
        // Write to a temp file and rename, so an interrupted first run can
        // never leave a truncated model that later loads as corrupt.
        File tmp = new File(ctx.getFilesDir(), outName + ".tmp");
        try (InputStream in = new GZIPInputStream(ctx.getAssets().open(asset));
             FileOutputStream fos = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
            fos.getFD().sync();
        }
        if (tmp.length() == 0) throw new java.io.IOException("Empty model: " + asset);
        if (out.exists() && !out.delete())
            throw new java.io.IOException("Cannot replace " + outName);
        if (!tmp.renameTo(out))
            throw new java.io.IOException("Cannot install " + outName);
        try (FileOutputStream fos = new FileOutputStream(done)) {
            fos.write(String.valueOf(out.length()).getBytes("UTF-8"));
        }
        CrashLog.breadcrumb("extracted " + asset + " -> " + out.length() + " bytes");
        return out;
    }

    /** Start recording in the loaded model's language. */
    synchronized boolean start(Listener listener) {
        return start(listener, loadedLang);
    }

    /** Start recording. Returns false if busy or that language is not loaded. */
    synchronized boolean start(Listener listener, String lang) {
        if (busy || !isReadyFor(lang) || listener == null) return false;
        sessionLang = TextLogic.normalizeLang(lang);
        busy = true;
        recording = true;
        cancelRequested = false;
        try {
            nativeThread.execute(() -> recordLoop(listener));
        } catch (Throwable t) {
            busy = false;
            recording = false;
            CrashLog.recordCaught("engine start", t);
            return false;
        }
        return true;
    }

    /** Stop and deliver the transcription via onFinished. */
    void stop() { recording = false; }

    /** Stop and discard; onFinished is not called. */
    void cancel() { cancelRequested = true; recording = false; }

    private void recordLoop(Listener listener) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {}
        SessionText session = new SessionText();
        AudioRecord rec = null;
        boolean sessionActive = false;
        String failure = null;
        try {
            CrashLog.breadcrumb("recordLoop start " + sessionLang);
            String err = nativeStart(sessionLang);
            if (err != null && !err.isEmpty()) {
                failure = err;
            } else {
                sessionActive = true;
                CrashLog.breadcrumb("nativeStart ok");
            }

            int sr = 16000;
            if (failure == null) {
                int minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_FLOAT);
                int bufBytes = TextLogic.audioBufferBytes(minBuf, sr);
                CrashLog.breadcrumb("AudioRecord minBuf=" + minBuf + " buf=" + bufBytes);
                if (bufBytes < 0) {
                    failure = "Microphone unavailable (buffer size).";
                } else {
                    try {
                        rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, sr,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT,
                                bufBytes);
                    } catch (Throwable t) {
                        failure = "Microphone unavailable: " + shortMsg(t);
                        CrashLog.recordCaught("AudioRecord constructor", t);
                    }
                }
                if (failure == null && rec != null
                        && rec.getState() != AudioRecord.STATE_INITIALIZED) {
                    failure = "Microphone unavailable.";
                }
                if (failure == null && rec != null) {
                    try {
                        rec.startRecording();
                        if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                            failure = "Microphone did not start.";
                        else
                            CrashLog.breadcrumb("AudioRecord recording");
                    } catch (Throwable t) {
                        failure = "Microphone did not start: " + shortMsg(t);
                        CrashLog.recordCaught("AudioRecord.startRecording", t);
                    }
                }
            }

            if (failure == null && rec != null) {
                float[] chunk = new float[sr / 10]; // 100 ms
                long segmentStartMs = System.currentTimeMillis();
                long silenceMs = 0;
                long lastPartialPostMs = 0;
                int readErrors = 0;
                boolean firstPush = true;
                long audioMsTotal = 0, pushMsTotal = 0;
                boolean slowNotified = false;
                while (recording) {
                    int read;
                    try {
                        read = rec.read(chunk, 0, chunk.length, AudioRecord.READ_BLOCKING);
                    } catch (Throwable t) {
                        failure = "Microphone read error: " + shortMsg(t);
                        CrashLog.recordCaught("AudioRecord.read", t);
                        break;
                    }
                    if (read < 0) {
                        // Error code (e.g. ERROR_INVALID_OPERATION): never
                        // busy-loop on it; give up after a short run.
                        if (++readErrors >= 25) {
                            failure = "Microphone read error (" + read + ").";
                            CrashLog.breadcrumb("AudioRecord read error " + read);
                            break;
                        }
                        try { Thread.sleep(20); } catch (InterruptedException ignored) {}
                        continue;
                    }
                    if (read == 0) continue;
                    readErrors = 0;
                    float[] pcm = read == chunk.length ? chunk
                            : java.util.Arrays.copyOf(chunk, read);
                    double sum = 0;
                    for (int i = 0; i < read; i++) sum += (double) chunk[i] * chunk[i];
                    double rms = Math.sqrt(sum / read);
                    float amp = Math.min(1f, (float) rms * 4.5f);
                    postSafe("onAmplitude", () -> listener.onAmplitude(amp));
                    silenceMs = rms < 0.01 ? silenceMs + 100 : 0;

                    long pushStart = System.nanoTime();
                    boolean committedChanged = session.apply(nativePush(pcm));
                    pushMsTotal += (System.nanoTime() - pushStart) / 1000000;
                    audioMsTotal += read * 1000L / sr;
                    // Slow-CPU safeguard: if ASR compute persistently takes
                    // longer than the audio it processes, tell the UI once
                    // so live typing can fall back to insert-on-stop.
                    if (!slowNotified && audioMsTotal >= 5000
                            && pushMsTotal > audioMsTotal * 1.15) {
                        slowNotified = true;
                        CrashLog.breadcrumb("slow CPU: push=" + pushMsTotal
                                + "ms audio=" + audioMsTotal + "ms");
                        postSafe("onSlowCpu", () -> listener.onSlowCpu());
                    }
                    if (committedChanged) {
                        String committed = session.committedText();
                        String partial = session.partialText();
                        postSafe("onCommitted",
                                () -> listener.onCommitted(committed, partial));
                    }
                    if (firstPush) {
                        firstPush = false;
                        CrashLog.breadcrumb("first nativePush ok");
                    }

                    long now = System.currentTimeMillis();
                    if (now - lastPartialPostMs >= 250) {
                        lastPartialPostMs = now;
                        String tail = session.tail(600);
                        int words = session.words();
                        String partial = session.partialText();
                        postSafe("onPartialTail", () -> listener.onPartialTail(tail, words));
                        postSafe("onPartialText", () -> listener.onPartialText(partial));
                    }

                    // Segment very long sessions at a pause: finish this
                    // native session, keep its text, start a fresh one.
                    if (TextLogic.shouldSegment(now - segmentStartMs, silenceMs,
                            session.segmentHasText(), session.partialEmpty())) {
                        session.apply(nativeFinish());
                        sessionActive = false;
                        session.closeSegment();
                        String committed = session.committedText();
                        postSafe("onCommitted",
                                () -> listener.onCommitted(committed, ""));
                        String err2 = nativeStart(sessionLang);
                        if (err2 != null && !err2.isEmpty()) {
                            failure = err2;
                            break;
                        }
                        sessionActive = true;
                        segmentStartMs = System.currentTimeMillis();
                        silenceMs = 0;
                        CrashLog.breadcrumb("segment restarted");
                    }
                }
            }
        } catch (Throwable t) {
            // Includes native-call Java exceptions and any unexpected bug:
            // surface as an error, never kill the process from this thread.
            failure = "Recording error: " + shortMsg(t);
            CrashLog.recordCaught("recordLoop", t);
        } finally {
            recording = false;
            if (rec != null) {
                try { rec.stop(); } catch (Throwable ignored) {}
                try { rec.release(); } catch (Throwable ignored) {}
            }
            if (sessionActive) {
                // Exactly one finish for the live native session.
                try {
                    session.apply(nativeFinish());
                } catch (Throwable t) {
                    if (failure == null) failure = "Recording error: " + shortMsg(t);
                    CrashLog.recordCaught("nativeFinish", t);
                }
                sessionActive = false;
            }
            try { session.closeSegment(); } catch (Throwable ignored) {}
            busy = false;
        }

        if (cancelRequested) {
            CrashLog.breadcrumb("recordLoop cancelled");
            return;
        }
        String text = session.fullText();
        int words = session.words();
        if (failure == null || !text.isEmpty()) {
            // Deliver whatever was transcribed even if a late failure hit,
            // so dictated text is never silently lost.
            if (failure != null)
                CrashLog.breadcrumb("delivering partial text after failure: " + failure);
            CrashLog.breadcrumb("recordLoop finished, " + words + " words");
            postSafe("onFinished", () -> listener.onFinished(text, words));
        } else {
            CrashLog.breadcrumb("recordLoop error: " + failure);
            String msg = failure;
            postSafe("onError", () -> listener.onError(msg));
        }
    }

    /**
     * Accumulates committed/partial events across native segments.
     * Word count is incremental (counted per commit piece, never by
     * re-splitting the whole transcript).
     */
    private static class SessionText {
        private final StringBuilder total = new StringBuilder();   // closed segments
        private final StringBuilder segment = new StringBuilder(); // current segment committed
        private String partial = "";
        private int committedWords = 0;   // closed segments + current segment
        private int segmentWords = 0;
        private String committedCache = null; // invalidated on any change

        /** Apply native events; true when committed text changed. */
        boolean apply(String json) {
            if (json == null || json.equals("[]")) return false;
            boolean committedChanged = false;
            try {
                JSONArray events = new JSONArray(json);
                for (int i = 0; i < events.length(); i++) {
                    JSONObject e = events.getJSONObject(i);
                    String type = e.optString("type");
                    if (type.equals("commit")) {
                        String text = wordsText(e.optJSONArray("words"));
                        if (!text.isEmpty()) {
                            if (segment.length() > 0) segment.append(' ');
                            segment.append(text);
                            int w = TextLogic.countWords(text);
                            segmentWords += w;
                            committedWords += w;
                            committedChanged = true;
                        }
                        partial = "";
                    } else if (type.equals("replace")) {
                        // Full-context second pass replaces this segment's text.
                        String repl = wordsText(e.optJSONArray("words"));
                        committedWords -= segmentWords;
                        segment.setLength(0);
                        segment.append(repl);
                        segmentWords = TextLogic.countWords(repl);
                        committedWords += segmentWords;
                        committedChanged = true;
                        partial = "";
                    } else if (type.equals("partial")) {
                        String open = wordsText(e.optJSONArray("open"));
                        String tail = wordsText(e.optJSONArray("tail"));
                        partial = (open + " " + tail).trim();
                    }
                }
            } catch (Exception ignored) {}
            if (committedChanged) committedCache = null;
            return committedChanged;
        }

        /** All committed text so far (closed segments + current segment). */
        String committedText() {
            if (committedCache != null) return committedCache;
            String seg = segment.toString().trim();
            String tot = total.toString().trim();
            committedCache = tot.isEmpty() ? seg
                    : seg.isEmpty() ? tot : tot + " " + seg;
            return committedCache;
        }

        String partialText() { return partial; }

        void closeSegment() {
            String seg = segment.toString().trim();
            if (!seg.isEmpty()) {
                if (total.length() > 0) total.append(' ');
                total.append(seg);
            }
            segment.setLength(0);
            segmentWords = 0;
            partial = "";
            committedCache = null;
        }

        boolean segmentHasText() { return segment.length() > 0; }
        boolean partialEmpty() { return partial.isEmpty(); }

        int words() { return committedWords + TextLogic.countWords(partial); }

        /** Bounded tail across total + segment + partial; copies at most ~maxLen chars. */
        String tail(int maxLen) {
            // Collect pieces newest-first until we have enough, then reverse.
            java.util.List<String> pieces = new java.util.ArrayList<>();
            int have = 0;
            if (!partial.isEmpty()) { pieces.add(partial); have += partial.length() + 1; }
            if (have < maxLen && segment.length() > 0) {
                int take = Math.min(segment.length(), maxLen - have);
                pieces.add(segment.substring(segment.length() - take));
                have += take + 1;
            }
            if (have < maxLen && total.length() > 0) {
                int take = Math.min(total.length(), maxLen - have);
                pieces.add(total.substring(total.length() - take));
            }
            StringBuilder sb = new StringBuilder();
            for (int i = pieces.size() - 1; i >= 0; i--) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(pieces.get(i));
            }
            String joined = sb.toString().trim();
            boolean truncated = total.length() + segment.length() + partial.length() > maxLen;
            return truncated ? TextLogic.tail(joined, maxLen) : joined;
        }

        String fullText() { return total.toString().trim(); }

        private static String wordsText(JSONArray words) {
            if (words == null) return "";
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < words.length(); i++) {
                JSONObject o = words.optJSONObject(i);
                String t = o != null ? o.optString("text") : "";
                if (t.isEmpty()) continue;
                if (sb.length() > 0 && !t.equals("\n") && !t.equals("\n\n")) sb.append(' ');
                sb.append(t);
            }
            return sb.toString().trim();
        }
    }
}
