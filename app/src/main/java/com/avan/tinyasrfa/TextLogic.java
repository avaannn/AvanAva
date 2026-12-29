package com.avan.tinyasrfa;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure text logic for long-transcription stability. No Android imports, so it
 * can be stress-tested on the host JVM (see tests/TextLogicTest.java).
 */
final class TextLogic {
    private TextLogic() {}

    static final int MAX_CHUNK = 1000;

    /**
     * Split text into chunks of at most maxLen chars, preferring to break at
     * the last whitespace inside the window so words are not cut in half.
     * Never splits a surrogate pair. Concatenating the chunks reproduces the
     * input exactly.
     */
    static List<String> chunk(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        if (maxLen < 16) maxLen = 16;
        int i = 0, n = text.length();
        while (i < n) {
            int end = Math.min(n, i + maxLen);
            if (end < n) {
                int ws = -1;
                for (int j = end - 1; j > i + maxLen / 2; j--) {
                    if (Character.isWhitespace(text.charAt(j))) { ws = j; break; }
                }
                if (ws > i) end = ws + 1; // keep the space at the end of this chunk
                if (end > i && end < n
                        && Character.isHighSurrogate(text.charAt(end - 1))
                        && Character.isLowSurrogate(text.charAt(end))) {
                    end--;
                }
            }
            out.add(text.substring(i, end));
            i = end;
        }
        return out;
    }

    /** Last maxLen chars of text, prefixed with an ellipsis when truncated. */
    static String tail(String text, int maxLen) {
        if (text == null) return "";
        if (text.length() <= maxLen) return text;
        int start = text.length() - maxLen;
        if (start > 0 && Character.isLowSurrogate(text.charAt(start))) start++;
        return "…" + text.substring(start);
    }

    /** Count words in a small piece of text (a commit event, not a whole transcript). */
    static int countWords(String piece) {
        if (piece == null) return 0;
        int words = 0;
        boolean inWord = false;
        for (int i = 0; i < piece.length(); i++) {
            if (Character.isWhitespace(piece.charAt(i))) {
                inWord = false;
            } else if (!inWord) {
                inWord = true;
                words++;
            }
        }
        return words;
    }

    /**
     * Decide whether a very long native ASR session should be segmented:
     * finish the current segment and start a fresh native session, so the
     * session state and its full-context finish pass stay bounded.
     * Segment only at a pause, never mid-word: either a long pause after
     * 90 s, or any short pause after a hard 8-minute cap.
     */
    static boolean shouldSegment(long segmentMs, long silenceMs,
                                 boolean hasCommittedText, boolean partialEmpty) {
        if (!hasCommittedText || !partialEmpty) return false;
        if (segmentMs >= 90_000 && silenceMs >= 1_500) return true;
        return segmentMs >= 480_000 && silenceMs >= 600;
    }

    /**
     * History caps: newest first. Returns how many entries to keep given each
     * entry's char length, honoring a max entry count and a max total chars.
     * The newest entry is always kept (already size-capped by the caller).
     */
    static int historyKeepCount(int[] entryCharsNewestFirst, int maxEntries, int maxTotalChars) {
        long total = 0;
        int keep = 0;
        for (int len : entryCharsNewestFirst) {
            if (keep >= maxEntries) break;
            if (keep > 0 && total + len > maxTotalChars) break;
            total += len;
            keep++;
        }
        return keep;
    }

    /** Cap a single history entry, keeping the tail (most recent speech). */
    static String capEntry(String text, int maxChars) {
        if (text == null) return "";
        if (text.length() <= maxChars) return text;
        return tail(text, maxChars);
    }

    /**
     * AudioRecord buffer size in bytes for 16 kHz mono float PCM.
     * Returns -1 when the device reports an invalid minimum (caller must
     * surface an error instead of constructing AudioRecord). Otherwise the
     * v1.2-proven size: at least the device minimum, ~2 s of float PCM.
     * v1.3 doubled this to ~4 s; some devices reject oversized buffers in
     * the AudioRecord constructor, so stay at the size known to work.
     */
    static int audioBufferBytes(int minBufferBytes, int sampleRate) {
        if (minBufferBytes <= 0 || sampleRate <= 0) return -1;
        return Math.max(minBufferBytes, sampleRate * 4 * 2);
    }

    /**
     * Verify that the inserted range in a field still holds exactly the text
     * we inserted, before Undo removes it. Returns false if the user edited
     * inside the range, so Undo must abort instead of corrupting their text.
     */
    static boolean undoRangeIntact(String fieldText, int start, String inserted) {
        if (fieldText == null || inserted == null) return false;
        if (start < 0 || start + inserted.length() > fieldText.length()) return false;
        return fieldText.regionMatches(start, inserted, 0, inserted.length());
    }

    // ---------------- v1.4: languages ----------------

    static final String LANG_FA = "fa";
    static final String LANG_EN = "en";

    /** Normalize any stored/passed language value to "fa" or "en". */
    static String normalizeLang(String lang) {
        return LANG_EN.equals(lang) ? LANG_EN : LANG_FA;
    }

    static String otherLang(String lang) {
        return LANG_EN.equals(normalizeLang(lang)) ? LANG_FA : LANG_EN;
    }

    static String langLabel(String lang) {
        return LANG_EN.equals(normalizeLang(lang)) ? "English" : "Farsi / Persian";
    }

    static String langCode(String lang) {
        return LANG_EN.equals(normalizeLang(lang)) ? "EN" : "FA";
    }

    static boolean isRtlLang(String lang) {
        return LANG_FA.equals(normalizeLang(lang));
    }

    /** Model asset / extracted file names for a language. */
    static String modelAsset(String lang) {
        return LANG_EN.equals(normalizeLang(lang)) ? "en.tzf.gz" : "fa.tzf.gz";
    }

    static String modelFile(String lang) {
        return LANG_EN.equals(normalizeLang(lang)) ? "en.tzf" : "fa.tzf";
    }

    /** True if the first strong directional character is in an RTL script. */
    static boolean isRtlText(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0x0590 && c <= 0x08FF) return true;   // Hebrew/Arabic blocks
            if (Character.isLetter(c)) return false;
        }
        return false;
    }

    // ---------------- v1.4: live typing ----------------

    /**
     * Prefix to put before the first dictated words so they join existing
     * field text cleanly: one space when the character before the cursor is
     * a word character or closing punctuation, none at field start, after
     * whitespace, or after opening punctuation. charBefore is -1 when the
     * cursor is at the very start of the field.
     */
    static String leadingPrefix(int charBefore, String firstText) {
        if (charBefore < 0 || firstText == null || firstText.isEmpty()) return "";
        char b = (char) charBefore;
        if (Character.isWhitespace(b)) return "";
        if ("([{«\"'“‘".indexOf(b) >= 0) return "";
        char f = firstText.charAt(0);
        if (Character.isWhitespace(f)) return "";
        if (".,!?؟،؛:%)]}»\"'”’".indexOf(f) >= 0) return "";
        return " ";
    }

    /**
     * Delta to append to reach desiredInserted from alreadyInserted, or
     * null when desired no longer extends what is in the field (the
     * full-context second pass rewrote earlier words) and the caller must
     * reconcile the range instead. Never re-scans more than the inserted
     * session text itself.
     */
    static String liveDelta(String alreadyInserted, String desiredInserted) {
        if (alreadyInserted == null) alreadyInserted = "";
        if (desiredInserted == null) desiredInserted = "";
        if (desiredInserted.startsWith(alreadyInserted))
            return desiredInserted.substring(alreadyInserted.length());
        return null;
    }

    /**
     * Common prefix/suffix lengths between the text currently in the field
     * range and the desired text, for in-place reconciliation: replace
     * current[prefix .. len-suffix) with desired[prefix .. len-suffix).
     * Returns {prefix, suffix}; suffix never overlaps prefix.
     */
    static int[] reconcileSpan(String current, String desired) {
        if (current == null) current = "";
        if (desired == null) desired = "";
        int maxPre = Math.min(current.length(), desired.length());
        int pre = 0;
        while (pre < maxPre && current.charAt(pre) == desired.charAt(pre)) pre++;
        int maxSuf = Math.min(current.length() - pre, desired.length() - pre);
        int suf = 0;
        while (suf < maxSuf
                && current.charAt(current.length() - 1 - suf)
                        == desired.charAt(desired.length() - 1 - suf)) suf++;
        // Do not split surrogate pairs at the edit boundaries.
        if (pre > 0 && pre < current.length()
                && Character.isHighSurrogate(current.charAt(pre - 1))
                && Character.isLowSurrogate(current.charAt(pre))) pre--;
        if (suf > 0) {
            int ci = current.length() - suf;
            if (ci > 0 && Character.isHighSurrogate(current.charAt(ci - 1))
                    && Character.isLowSurrogate(current.charAt(ci))) suf--;
        }
        return new int[]{pre, suf};
    }
}
