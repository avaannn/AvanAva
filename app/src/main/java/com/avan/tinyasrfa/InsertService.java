package com.avan.tinyasrfa;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * Narrow Accessibility service: its only job is to insert AvanAva's
 * transcription into the currently focused editable field (e.g. WhatsApp /
 * Telegram message box) and to undo that insertion. It does not read, log,
 * or store any other screen content; everything stays on-device.
 *
 * Insertion is chunked (~1000 chars max per chunk, verified after each
 * chunk) so very long transcriptions never land as one giant paste.
 * Clipboard + ACTION_PASTE is tried first because it respects the caret and
 * the host app's own input handling; an ACTION_SET_TEXT splice is the
 * fallback when paste is refused.
 */
public class InsertService extends AccessibilityService {
    private static volatile InsertService instance;
    private final Handler ui = new Handler(Looper.getMainLooper());

    static InsertService get() { return instance; }

    interface InsertCallback {
        void onProgress(int insertedChars, int totalChars);
        /** All text inserted. undoToken can be passed to undo(). */
        void onInserted(UndoToken undoToken);
        /** Nothing inserted (no field / refused). Caller shows preview+copy. */
        void onFailed(String reason);
        /** Part inserted, remainder copied to clipboard. Undo still available. */
        void onPartial(UndoToken undoToken, int insertedChars, String remainder);
    }

    interface UndoCallback {
        void onUndone();
        void onUndoFailed(String reason);
    }

    /** Everything needed to remove exactly what was inserted. */
    static class UndoToken {
        String packageName;
        int start;              // insertion start in the field
        String inserted;        // exact inserted text
        String replacedSelection; // text the first paste replaced (may be "")
    }

    @Override protected void onServiceConnected() {
        instance = this;
        try {
            CrashLog.install(this);
            CrashLog.breadcrumb("InsertService connected");
        } catch (Throwable ignored) {}
    }

    @Override public boolean onUnbind(android.content.Intent intent) {
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        // Intentionally ignored: we only look at the focused field at the
        // moment the user asks to insert/undo.
    }

    @Override public void onInterrupt() {}

    // ---------------- insert ----------------

    void insert(String fullText, InsertCallback cb) {
        AccessibilityNodeInfo node = focusedEditable();
        if (node == null) {
            cb.onFailed(L.s(this, "no_field"));
            return;
        }
        Job job = new Job();
        job.full = fullText;
        job.chunks = TextLogic.chunk(fullText, TextLogic.MAX_CHUNK);
        job.packageName = String.valueOf(node.getPackageName());
        String fieldText = fieldText(node);
        int selStart = node.getTextSelectionStart();
        int selEnd = node.getTextSelectionEnd();
        if (selStart < 0 || selEnd < selStart || selEnd > fieldText.length()) {
            selStart = selEnd = fieldText.length();
        }
        job.cursor = selStart;
        job.start = selStart;
        job.selectionLen = selEnd - selStart;
        job.replacedSelection = job.selectionLen > 0
                ? fieldText.substring(selStart, selEnd) : "";
        job.cb = cb;
        copyToClipboard(fullText); // auto-copy in all cases
        ui.post(() -> insertNextChunk(job));
    }

    private static class Job {
        String full;
        List<String> chunks;
        int idx = 0;
        int insertedChars = 0;
        int cursor;
        int start;
        int selectionLen;
        String replacedSelection = "";
        String packageName;
        boolean cancelled = false;
        InsertCallback cb;
    }

    private Job currentJob;

    void cancelInsert() {
        if (currentJob != null) currentJob.cancelled = true;
    }

    private void insertNextChunk(Job job) {
        currentJob = job;
        if (job.cancelled || job.idx >= job.chunks.size()) {
            finishInsert(job);
            return;
        }
        String chunk = job.chunks.get(job.idx);
        AccessibilityNodeInfo node = focusedEditable();
        if (node == null || !job.packageName.equals(String.valueOf(node.getPackageName()))) {
            finishInsert(job); // focus lost / app switched: remainder to clipboard
            return;
        }
        String before = fieldText(node);
        int expectedLen = before.length() - (job.idx == 0 ? job.selectionLen : 0)
                + chunk.length();

        boolean ok = false;
        copyToClipboard(chunk);
        if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            AccessibilityNodeInfo after = focusedEditable();
            // Content-based verification: exact length, or the chunk text
            // present at the cursor (host may normalize whitespace). Never
            // fall through to the splice if the paste actually landed, or
            // the chunk would be inserted twice.
            ok = after != null && verifyInserted(fieldText(after), job.cursor,
                    chunk, expectedLen);
        }
        if (!ok) {
            // Fallback: splice the chunk in with ACTION_SET_TEXT.
            AccessibilityNodeInfo cur = focusedEditable();
            if (cur != null) {
                String curText = fieldText(cur);
                int from = Math.min(job.cursor, curText.length());
                int to = Math.min(from + (job.idx == 0 ? job.selectionLen : 0), curText.length());
                String spliced = curText.substring(0, from) + chunk + curText.substring(to);
                Bundle args = new Bundle();
                args.putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, spliced);
                if (cur.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    setSelection(cur, from + chunk.length(), from + chunk.length());
                    AccessibilityNodeInfo after = focusedEditable();
                    ok = after != null && verifyInserted(fieldText(after), from,
                            chunk, expectedLen);
                }
            }
        }
        if (!ok) {
            finishInsert(job);
            return;
        }
        job.idx++;
        job.insertedChars += chunk.length();
        job.cursor += chunk.length();
        job.cb.onProgress(job.insertedChars, job.full.length());
        // Small gap between chunks so the host app can settle; also keeps
        // the UI thread free between chunks on very long text.
        ui.postDelayed(() -> insertNextChunk(job), 60);
    }

    private void finishInsert(Job job) {
        currentJob = null;
        UndoToken token = new UndoToken();
        token.packageName = job.packageName;
        token.start = job.start;
        token.inserted = job.full.substring(0, job.insertedChars);
        token.replacedSelection = job.replacedSelection;
        if (job.insertedChars == 0) {
            copyToClipboard(job.full);
            job.cb.onFailed(L.s(this, "app_refused"));
        } else if (job.insertedChars < job.full.length()) {
            String remainder = job.full.substring(job.insertedChars);
            copyToClipboard(remainder);
            job.cb.onPartial(token, job.insertedChars, remainder);
        } else {
            copyToClipboard(job.full);
            job.cb.onInserted(token);
        }
    }


    // ---------------- live typing session (v1.4) ----------------

    /**
     * One live-typing dictation bound to the field that was focused when it
     * began. Committed words are appended as they finalize; every append
     * first verifies the field is still the same app, the already-inserted
     * range is intact, and the cursor still sits right after it. Any
     * mismatch (focus loss, app switch, user edit, refusal) bails out:
     * live typing stops and the caller falls back to preview + auto-copy.
     * Text is never typed into a different field than dictation started in.
     */
    static class LiveSession {
        String packageName;
        int start;
        int selectionLen;
        String replacedSelection = "";
        int charBefore = -1;
        final StringBuilder inserted = new StringBuilder();
        boolean bailed = false;

        String insertedText() { return inserted.toString(); }
        boolean hasInserted() { return inserted.length() > 0; }

        UndoToken toToken() {
            UndoToken t = new UndoToken();
            t.packageName = packageName;
            t.start = start;
            t.inserted = inserted.toString();
            t.replacedSelection = replacedSelection;
            return t;
        }
    }

    /** Begin a live session on the focused field, or null if none is focused. */
    LiveSession beginLive() {
        try {
            AccessibilityNodeInfo node = focusedEditable();
            if (node == null) return null;
            LiveSession s = new LiveSession();
            s.packageName = String.valueOf(node.getPackageName());
            String fieldText = fieldText(node);
            int selStart = node.getTextSelectionStart();
            int selEnd = node.getTextSelectionEnd();
            if (selStart < 0 || selEnd < selStart || selEnd > fieldText.length()) {
                selStart = selEnd = fieldText.length();
            }
            s.start = selStart;
            s.selectionLen = selEnd - selStart;
            s.replacedSelection = s.selectionLen > 0
                    ? fieldText.substring(selStart, selEnd) : "";
            s.charBefore = selStart > 0 ? fieldText.charAt(selStart - 1) : -1;
            return s;
        } catch (Throwable t) {
            CrashLog.recordCaught("beginLive", t);
            return null;
        }
    }

    /**
     * Verify the live range is exactly as we left it. Returns the node when
     * safe to continue, null (and marks the session bailed) otherwise.
     */
    private AccessibilityNodeInfo verifyLive(LiveSession s) {
        AccessibilityNodeInfo node = focusedEditable();
        if (node == null
                || !s.packageName.equals(String.valueOf(node.getPackageName()))) {
            s.bailed = true;
            return null;
        }
        String fieldText = fieldText(node);
        if (s.hasInserted()
                && !TextLogic.undoRangeIntact(fieldText, s.start, s.insertedText())) {
            s.bailed = true; // user edited inside the inserted range
            return null;
        }
        int cursor = s.start + s.inserted.length();
        int selStart = node.getTextSelectionStart();
        int selEnd = node.getTextSelectionEnd();
        if (s.hasInserted() && selStart >= 0 && (selStart != cursor || selEnd != cursor)) {
            s.bailed = true; // user moved the cursor: stop typing live
            return null;
        }
        return node;
    }

    /** Append a committed delta. False = bailed; caller falls back. */
    boolean liveAppend(LiveSession s, String delta) {
        if (s == null || s.bailed) return false;
        if (delta == null || delta.isEmpty()) return true;
        try {
            for (String chunk : TextLogic.chunk(delta, TextLogic.MAX_CHUNK)) {
                AccessibilityNodeInfo node = verifyLive(s);
                if (node == null) return false;
                int cursor = s.start + s.inserted.length();
                boolean first = !s.hasInserted();
                if (!pasteAt(node, cursor, first ? s.selectionLen : 0, chunk)) {
                    s.bailed = true;
                    return false;
                }
                s.inserted.append(chunk);
            }
            return true;
        } catch (Throwable t) {
            CrashLog.recordCaught("liveAppend", t);
            s.bailed = true;
            return false;
        }
    }

    /**
     * Reconcile the inserted range to desired (full-context second pass
     * rewrote earlier words). Only when the range is verified intact;
     * otherwise bail and leave the live text as typed.
     */
    boolean liveReconcile(LiveSession s, String desired) {
        if (s == null || s.bailed) return false;
        if (desired == null) desired = "";
        if (desired.equals(s.insertedText())) return true;
        String delta = TextLogic.liveDelta(s.insertedText(), desired);
        if (delta != null) return liveAppend(s, delta);
        try {
            AccessibilityNodeInfo node = verifyLive(s);
            if (node == null) return false;
            int[] span = TextLogic.reconcileSpan(s.insertedText(), desired);
            int from = s.start + span[0];
            int to = s.start + s.inserted.length() - span[1];
            String replacement = desired.substring(span[0], desired.length() - span[1]);
            boolean ok;
            if (replacement.isEmpty()) {
                ok = setSelection(node, from, to)
                        && node.performAction(AccessibilityNodeInfo.ACTION_CUT);
            } else {
                ok = pasteAt(node, from, to - from, replacement);
            }
            if (!ok) { s.bailed = true; return false; }
            AccessibilityNodeInfo after = focusedEditable();
            if (after == null
                    || !TextLogic.undoRangeIntact(fieldText(after), s.start, desired)) {
                s.bailed = true;
                return false;
            }
            s.inserted.setLength(0);
            s.inserted.append(desired);
            setSelection(after, s.start + desired.length(), s.start + desired.length());
            return true;
        } catch (Throwable t) {
            CrashLog.recordCaught("liveReconcile", t);
            s.bailed = true;
            return false;
        }
    }

    /** Cancel: remove exactly the live-inserted verified range. */
    void cancelLive(LiveSession s, UndoCallback cb) {
        if (s == null || !s.hasInserted()) {
            cb.onUndone();
            return;
        }
        undo(s.toToken(), cb, false);
    }

    /**
     * Paste text at [cursor, cursor+replaceLen) with verification, falling
     * back to an ACTION_SET_TEXT splice. Mirrors the chunk inserter.
     */
    private boolean pasteAt(AccessibilityNodeInfo node, int cursor,
                            int replaceLen, String text) {
        String before = fieldText(node);
        int expectedLen = before.length() - replaceLen + text.length();
        if (replaceLen > 0) setSelection(node, cursor, cursor + replaceLen);
        else if (node.getTextSelectionStart() != cursor) setSelection(node, cursor, cursor);
        copyToClipboard(text);
        AccessibilityNodeInfo fresh = focusedEditable();
        if (fresh != null && fresh.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            AccessibilityNodeInfo after = focusedEditable();
            if (after != null && verifyInserted(fieldText(after), cursor, text, expectedLen))
                return true;
        }
        AccessibilityNodeInfo cur = focusedEditable();
        if (cur == null) return false;
        String curText = fieldText(cur);
        // If the paste actually landed but verification was inconclusive,
        // the range already holds the text: do not splice a second copy.
        if (TextLogic.undoRangeIntact(curText, cursor, text)
                && curText.length() == expectedLen) return true;
        int from = Math.min(cursor, curText.length());
        int to = Math.min(from + replaceLen, curText.length());
        String spliced = curText.substring(0, from) + text + curText.substring(to);
        Bundle args = new Bundle();
        args.putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, spliced);
        if (!cur.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false;
        setSelection(cur, from + text.length(), from + text.length());
        AccessibilityNodeInfo after = focusedEditable();
        return after != null && verifyInserted(fieldText(after), from, text, expectedLen);
    }

    // ---------------- undo ----------------

    void undo(UndoToken token, UndoCallback cb) {
        undo(token, cb, true);
    }

    void undo(UndoToken token, UndoCallback cb, boolean keepOnClipboard) {
        if (token == null || token.inserted.isEmpty()) {
            cb.onUndoFailed(L.s(this, "nothing_undo"));
            return;
        }
        ui.post(() -> undoNextChunk(token, token.inserted.length(), cb, keepOnClipboard));
    }

    private void undoNextChunk(UndoToken token, int remaining, UndoCallback cb,
                               boolean keepOnClipboard) {
        AccessibilityNodeInfo node = focusedEditable();
        if (node == null || !token.packageName.equals(String.valueOf(node.getPackageName()))) {
            cb.onUndoFailed(L.s(this, "undo_same_app"));
            return;
        }
        String fieldText = fieldText(node);
        String stillInserted = token.inserted.substring(0, remaining);
        if (!TextLogic.undoRangeIntact(fieldText, token.start, stillInserted)) {
            cb.onUndoFailed(L.s(this, "undo_edited"));
            return;
        }
        int remove = Math.min(remaining, TextLogic.MAX_CHUNK);
        int from = token.start + remaining - remove;
        int to = token.start + remaining;
        boolean ok = false;
        if (setSelection(node, from, to)
                && node.performAction(AccessibilityNodeInfo.ACTION_CUT)) {
            AccessibilityNodeInfo after = focusedEditable();
            ok = after != null && fieldText(after).length() == fieldText.length() - remove;
        }
        if (!ok) {
            AccessibilityNodeInfo cur = focusedEditable();
            if (cur != null) {
                String curText = fieldText(cur);
                if (to <= curText.length()) {
                    String spliced = curText.substring(0, from) + curText.substring(to);
                    Bundle args = new Bundle();
                    args.putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, spliced);
                    ok = cur.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                }
            }
        }
        if (!ok) {
            cb.onUndoFailed(L.s(this, "app_refused_undo"));
            return;
        }
        int left = remaining - remove;
        if (left > 0) {
            ui.postDelayed(() -> undoNextChunk(token, left, cb, keepOnClipboard), 60);
            return;
        }
        // Restore any selection the original insertion replaced.
        if (!token.replacedSelection.isEmpty()) {
            AccessibilityNodeInfo cur = focusedEditable();
            if (cur != null) {
                setSelection(cur, token.start, token.start);
                copyToClipboard(token.replacedSelection);
                cur.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
        }
        setSelection(focusedEditable(), token.start, token.start);
        if (keepOnClipboard) copyToClipboard(token.inserted);
        cb.onUndone();
    }

    /**
     * Did this chunk land in the field at the cursor? Exact expected length
     * is the clean case; otherwise look for the chunk's text in a bounded
     * window around the cursor (host apps may trim/normalize).
     */
    private boolean verifyInserted(String afterText, int cursor, String chunk,
                                   int expectedLen) {
        if (afterText.length() == expectedLen
                && TextLogic.undoRangeIntact(afterText, cursor, chunk)) return true;
        String core = chunk.trim();
        if (core.isEmpty()) return afterText.length() >= expectedLen - chunk.length();
        int from = Math.max(0, cursor - 8);
        int to = Math.min(afterText.length(), cursor + chunk.length() + 64);
        if (from >= to) return false;
        String window = afterText.substring(from, to);
        String probe = core.length() > 64 ? core.substring(0, 64) : core;
        return window.contains(probe);
    }

    // ---------------- helpers ----------------

    /** The focused editable field, or null. Password fields are refused. */
    private AccessibilityNodeInfo focusedEditable() {
        try {
            AccessibilityNodeInfo node = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (node == null) return null;
            boolean editable = node.isEditable()
                    || (node.getClassName() != null
                        && node.getClassName().toString().contains("EditText"));
            if (!editable || node.isPassword()) return null;
            return node;
        } catch (Exception e) {
            return null;
        }
    }

    private String fieldText(AccessibilityNodeInfo node) {
        if (node == null) return "";
        if (node.isShowingHintText()) return "";
        CharSequence t = node.getText();
        return t == null ? "" : t.toString();
    }

    private boolean setSelection(AccessibilityNodeInfo node, int start, int end) {
        if (node == null) return false;
        Bundle args = new Bundle();
        args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start);
        args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end);
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
    }

    private void copyToClipboard(String text) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("AvanAva", text));
        } catch (Exception ignored) {}
    }
}
