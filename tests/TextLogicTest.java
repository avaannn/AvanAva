package com.avan.tinyasrfa;

import java.util.List;
import java.util.Random;

/**
 * Host-side stress tests for AvanAva long-text logic. Plain main(), no JUnit.
 * Run: javac -d /tmp/tl app/src/main/java/com/avan/tinyasrfa/TextLogic.java \
 *        tests/TextLogicTest.java && java -cp /tmp/tl com.avan.tinyasrfa.TextLogicTest
 */
public class TextLogicTest {
    private static int checks = 0;

    private static void check(boolean cond, String msg) {
        checks++;
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        long t0 = System.nanoTime();

        // --- Simulated very long dictation: ~30 min of Persian speech ---
        // ~130 words/min -> ~3900 words; use 6000 words to be safe.
        String[] words = {"سلام", "امروز", "جلسه", "فردا", "ساعت", "ده", "صبح",
                "در", "دفتر", "برگزار", "می‌شود،", "لطفاً", "گزارش", "را",
                "همراهتان", "بیاورید.", "آیا", "پیشنهاد", "جدید", "آماده", "است؟"};
        Random rnd = new Random(42);
        StringBuilder sb = new StringBuilder();
        int wordTarget = 6000;
        for (int i = 0; i < wordTarget; i++) {
            if (i > 0) sb.append(' ');
            sb.append(words[rnd.nextInt(words.length)]);
        }
        String longText = sb.toString();
        System.out.println("Simulated transcript: " + wordTarget + " words, "
                + longText.length() + " chars");
        check(TextLogic.countWords(longText) == wordTarget, "word count of long text");

        // --- Chunking: bounded, lossless, word-boundary respecting ---
        List<String> chunks = TextLogic.chunk(longText, TextLogic.MAX_CHUNK);
        StringBuilder rejoined = new StringBuilder();
        int maxChunk = 0;
        for (String c : chunks) {
            check(c.length() <= TextLogic.MAX_CHUNK, "chunk <= 1000 chars");
            check(!c.isEmpty(), "chunk non-empty");
            maxChunk = Math.max(maxChunk, c.length());
            rejoined.append(c);
        }
        check(rejoined.toString().equals(longText), "chunks rejoin losslessly");
        System.out.println("Chunks: " + chunks.size() + ", max chunk " + maxChunk + " chars");

        // Even bigger: 200k chars (~2 hours of speech).
        StringBuilder huge = new StringBuilder();
        while (huge.length() < 200_000) huge.append(longText).append(' ');
        String hugeText = huge.toString();
        List<String> hugeChunks = TextLogic.chunk(hugeText, TextLogic.MAX_CHUNK);
        StringBuilder hr = new StringBuilder();
        for (String c : hugeChunks) {
            check(c.length() <= TextLogic.MAX_CHUNK, "huge chunk bounded");
            hr.append(c);
        }
        check(hr.toString().equals(hugeText), "200k chars rejoin losslessly");
        System.out.println("Huge transcript: " + hugeText.length() + " chars -> "
                + hugeChunks.size() + " chunks, lossless");

        // No-whitespace pathological input + surrogate pairs.
        StringBuilder nospace = new StringBuilder();
        for (int i = 0; i < 5000; i++) nospace.append('ا');
        List<String> ns = TextLogic.chunk(nospace.toString(), 1000);
        check(ns.size() == 5, "no-space text chunks by length");
        String emoji = "سلام 😀 ".repeat(400);
        StringBuilder er = new StringBuilder();
        for (String c : TextLogic.chunk(emoji, 1000)) {
            check(c.length() <= 1000, "emoji chunk bounded");
            check(!Character.isHighSurrogate(c.charAt(c.length() - 1)),
                    "no split surrogate pair");
            er.append(c);
        }
        check(er.toString().equals(emoji), "emoji text lossless");

        // --- Undo range verification ---
        String field = "قبل " + longText + " بعد";
        int start = 4;
        check(TextLogic.undoRangeIntact(field, start, longText), "undo range intact");
        String edited = field.substring(0, start + 10) + "X" + field.substring(start + 11);
        check(!TextLogic.undoRangeIntact(edited, start, longText),
                "undo detects user edit inside range");
        check(!TextLogic.undoRangeIntact(field, -1, longText), "undo rejects bad start");
        check(!TextLogic.undoRangeIntact("short", 0, longText), "undo rejects overflow");
        // Chunked undo removal simulation: remove from the end in <=1000 pieces.
        String simField = field;
        int remaining = longText.length();
        int undoSteps = 0;
        while (remaining > 0) {
            int remove = Math.min(remaining, TextLogic.MAX_CHUNK);
            int from = start + remaining - remove;
            simField = simField.substring(0, from) + simField.substring(from + remove);
            remaining -= remove;
            undoSteps++;
        }
        check(simField.equals("قبل  بعد"), "chunked undo restores original field");
        System.out.println("Chunked undo: " + undoSteps + " steps, field restored exactly");

        // --- Tail rendering bounds ---
        String tail = TextLogic.tail(hugeText, 3500);
        check(tail.length() <= 3501, "tail bounded");
        check(tail.startsWith("…"), "tail marked truncated");
        check(TextLogic.tail("کوتاه", 3500).equals("کوتاه"), "short tail unchanged");
        check(TextLogic.tail(longText, 800).length() <= 801, "preview tail bounded");

        // --- Incremental word counting equals whole-text counting ---
        int incremental = 0;
        for (String c : chunks) incremental += TextLogic.countWords(c);
        check(incremental == wordTarget,
                "incremental word count " + incremental + " == " + wordTarget);

        // --- History caps ---
        int[] lens = new int[100];
        java.util.Arrays.fill(lens, 20_000);
        int keep = TextLogic.historyKeepCount(lens, 50, 200_000);
        check(keep == 10, "history total cap keeps 10 x 20k entries, got " + keep);
        int[] small = new int[100];
        java.util.Arrays.fill(small, 100);
        check(TextLogic.historyKeepCount(small, 50, 200_000) == 50,
                "history entry cap keeps 50");
        check(TextLogic.historyKeepCount(new int[]{500_000}, 50, 200_000) == 1,
                "newest entry always kept");
        check(TextLogic.capEntry(hugeText, 20_000).length() <= 20_001,
                "entry cap bounded");

        // --- Segmentation decision ---
        check(!TextLogic.shouldSegment(60_000, 5_000, true, true),
                "no segment before 90s");
        check(TextLogic.shouldSegment(120_000, 1_500, true, true),
                "segment at pause after 90s");
        check(!TextLogic.shouldSegment(120_000, 500, true, true),
                "no segment without a real pause");
        check(!TextLogic.shouldSegment(120_000, 2_000, true, false),
                "no segment mid-partial");
        check(!TextLogic.shouldSegment(120_000, 2_000, false, true),
                "no segment with no text");
        check(TextLogic.shouldSegment(480_000, 600, true, true),
                "hard cap segments at 8min short pause");

        // --- AudioRecord buffer sizing (v1.3.1 crash hardening) ---
        check(TextLogic.audioBufferBytes(-2, 16000) == -1,
                "invalid min buffer rejected");
        check(TextLogic.audioBufferBytes(0, 16000) == -1,
                "zero min buffer rejected");
        check(TextLogic.audioBufferBytes(4096, 16000) == 16000 * 4 * 2,
                "buffer is v1.2-proven ~2s float PCM, not v1.3 doubled size");
        check(TextLogic.audioBufferBytes(200_000, 16000) == 200_000,
                "device minimum larger than default is honored");


        // --- v1.4 language logic ---
        check(TextLogic.normalizeLang("en").equals("en"), "lang en");
        check(TextLogic.normalizeLang("fa").equals("fa"), "lang fa");
        check(TextLogic.normalizeLang(null).equals("fa"), "lang null -> fa");
        check(TextLogic.normalizeLang("xx").equals("fa"), "lang unknown -> fa");
        check(TextLogic.otherLang("fa").equals("en"), "other fa->en");
        check(TextLogic.otherLang("en").equals("fa"), "other en->fa");
        check(TextLogic.langLabel("fa").equals("Farsi / Persian"), "label fa");
        check(TextLogic.langLabel("en").equals("English"), "label en");
        check(TextLogic.langCode("fa").equals("FA"), "code FA");
        check(TextLogic.langCode("en").equals("EN"), "code EN");
        check(TextLogic.isRtlLang("fa") && !TextLogic.isRtlLang("en"), "rtl by lang");
        check(TextLogic.modelAsset("en").equals("en.tzf.gz"), "en asset");
        check(TextLogic.modelFile("fa").equals("fa.tzf"), "fa file");
        check(TextLogic.isRtlText("سلام دنیا"), "rtl text fa");
        check(!TextLogic.isRtlText("Hello world"), "ltr text en");
        check(TextLogic.isRtlText("123 سلام"), "rtl after digits");
        check(!TextLogic.isRtlText(""), "empty not rtl");

        // --- v1.4 leading prefix (joining existing field text) ---
        check(TextLogic.leadingPrefix(-1, "سلام").equals(""), "no prefix at field start");
        check(TextLogic.leadingPrefix(' ', "سلام").equals(""), "no prefix after space");
        check(TextLogic.leadingPrefix('\n', "Hello").equals(""), "no prefix after newline");
        check(TextLogic.leadingPrefix('م', "سلام").equals(" "), "space after fa word");
        check(TextLogic.leadingPrefix('o', "world").equals(" "), "space after en word");
        check(TextLogic.leadingPrefix('.', "Next").equals(" "), "space after period");
        check(TextLogic.leadingPrefix('(', "Hello").equals(""), "no space after open paren");
        check(TextLogic.leadingPrefix('o', ".").equals(""), "no space before punctuation");
        check(TextLogic.leadingPrefix('o', "").equals(""), "no prefix for empty text");

        // --- v1.4 live delta / reconcile ---
        check(TextLogic.liveDelta("", "سلام").equals("سلام"), "delta from empty");
        check(TextLogic.liveDelta("سلام", "سلام دنیا").equals(" دنیا"), "delta append");
        check(TextLogic.liveDelta("سلام دنیا", "سلام دنیا").equals(""), "delta none");
        check(TextLogic.liveDelta("سلام دنیا", "سلام جهان") == null,
                "rewrite needs reconcile");
        check(TextLogic.liveDelta("Hello wor", "Hello world.").equals("ld."),
                "delta en partial commit");
        int[] span = TextLogic.reconcileSpan("سلام دنیا امروز", "سلام جهان امروز");
        check("سلام دنیا امروز".substring(0, span[0]).equals("سلام "),
                "reconcile common prefix");
        String cur = "سلام دنیا امروز", des = "سلام جهان امروز";
        String rebuilt = cur.substring(0, span[0])
                + des.substring(span[0], des.length() - span[1])
                + cur.substring(cur.length() - span[1]);
        check(rebuilt.equals(des), "reconcile rebuilds desired exactly");
        int[] span2 = TextLogic.reconcileSpan("abc", "xyz");
        check(span2[0] == 0 && span2[1] == 0, "reconcile full replace");
        int[] span3 = TextLogic.reconcileSpan("same", "same");
        check(span3[0] == 4 && span3[1] == 0, "reconcile identical");

        // Simulated live session: 6000 words committed a few at a time into
        // a field that already has text; every delta appends exactly, a
        // mid-session second-pass rewrite reconciles, undo restores field.
        String field0 = "پیام قبلی";
        StringBuilder inserted = new StringBuilder();
        StringBuilder committed = new StringBuilder();
        String prefix = TextLogic.leadingPrefix(
                field0.charAt(field0.length() - 1), words[0]);
        check(prefix.equals(" "), "live session prefix");
        int liveAppends = 0;
        for (int i = 0; i < wordTarget; i += 3) {
            for (int j = i; j < Math.min(wordTarget, i + 3); j++) {
                if (committed.length() > 0) committed.append(' ');
                committed.append(words[(j * 7) % words.length]);
            }
            String desired = prefix + committed;
            String delta = TextLogic.liveDelta(inserted.toString(), desired);
            check(delta != null, "live delta always appends in simulation");
            for (String c : TextLogic.chunk(delta, TextLogic.MAX_CHUNK)) {
                check(c.length() <= TextLogic.MAX_CHUNK, "live chunk bounded");
                inserted.append(c);
            }
            liveAppends++;
        }
        check(inserted.toString().equals(prefix + committed.toString()),
                "live session inserted == committed exactly");
        // Second pass rewrites one early word: reconcile span rebuilds.
        String desired2 = inserted.toString().replaceFirst("سلام", "درود");
        check(TextLogic.liveDelta(inserted.toString(), desired2) == null,
                "second-pass rewrite detected");
        int[] sp = TextLogic.reconcileSpan(inserted.toString(), desired2);
        String rebuilt2 = inserted.substring(0, sp[0])
                + desired2.substring(sp[0], desired2.length() - sp[1])
                + inserted.substring(inserted.length() - sp[1]);
        check(rebuilt2.equals(desired2), "long reconcile exact");
        check(sp[0] > 0 && sp[1] > inserted.length() / 2,
                "reconcile touches only the changed word, span=" + sp[0] + "/" + sp[1]);
        String fieldAfter = field0 + desired2;
        check(TextLogic.undoRangeIntact(fieldAfter, field0.length(), desired2),
                "live undo range intact after reconcile");
        System.out.println("Live simulation: " + liveAppends + " appends, "
                + inserted.length() + " chars, reconcile span prefix=" + sp[0]
                + " suffix=" + sp[1]);

        // --- Timing: chunk+tail+count on 200k chars must be fast ---
        long t1 = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            TextLogic.chunk(hugeText, 1000);
            TextLogic.tail(hugeText, 3500);
        }
        long ms = (System.nanoTime() - t1) / 1_000_000;
        System.out.println("20x chunk+tail on " + hugeText.length() + " chars: " + ms + " ms");
        check(ms < 5000, "chunk/tail fast enough");

        long totalMs = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("ALL " + checks + " CHECKS PASSED in " + totalMs + " ms");
    }
}
