package com.avan.tinyasrfa;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Calm Dark (v1.4, concept 17, Things 3-inspired): soft near-black
 * background, dark-grey rounded containers, white text, grey secondary
 * text, blue accent only on the record button, switches, and small
 * indicators. No capsule buttons on the main page, no purple.
 */
final class Ui {
    private Ui() {}

    static final int BG = Color.rgb(17, 17, 19);          // #111113
    static final int SURFACE = Color.rgb(28, 28, 31);     // #1C1C1F
    static final int SURFACE2 = Color.rgb(36, 36, 40);    // #242428
    static final int HAIRLINE = Color.rgb(48, 48, 54);
    static final int BLUE = Color.rgb(46, 124, 246);      // #2E7CF6
    static final int TEXT = Color.rgb(245, 245, 247);
    static final int MUTED = Color.rgb(154, 154, 163);
    static final int RED = Color.rgb(255, 69, 58);
    static final int GREEN = Color.rgb(48, 209, 88);

    static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }

    // Cached Vazirmatn (loaded once per process, not per view/activity):
    // faster startup and consistent Persian UI type.
    private static Typeface faRegular, faBold;
    private static boolean faTried = false;

    static synchronized Typeface faFont(Context c, boolean bold) {
        if (!faTried) {
            faTried = true;
            try {
                faRegular = Typeface.createFromAsset(
                        c.getAssets(), "Vazirmatn-Regular.ttf");
                faBold = Typeface.createFromAsset(
                        c.getAssets(), "Vazirmatn-Bold.ttf");
            } catch (Throwable t) {
                faRegular = Typeface.DEFAULT;
                faBold = Typeface.DEFAULT_BOLD;
            }
        }
        Typeface f = bold ? faBold : faRegular;
        return f != null ? f : (bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    /** UI typeface for the app language (Vazirmatn when فارسی). */
    static Typeface uiFont(Context c, boolean bold) {
        return L.fa(c) ? faFont(c, bold)
                : (bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    }

    static TextView text(Context c, String s, int sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(uiFont(c, bold));
        return t;
    }

    /** Dark-grey rounded container, no stroke (Calm Dark surface). */
    static GradientDrawable surfaceBg(Context c, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(SURFACE);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable surface2Bg(Context c, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(SURFACE2);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    static GradientDrawable pillBg(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        if (stroke != 0) d.setStroke(1, stroke);
        return d;
    }

    /** Quiet Calm Dark button (dialogs / overlay actions). */
    static Button pillButton(Context c, String label, int sp) {
        Button b = new Button(c);
        b.setText(label);
        b.setTextSize(sp);
        b.setTextColor(TEXT);
        b.setAllCaps(false);
        b.setTypeface(uiFont(c, false));
        b.setBackground(surface2Bg(c, 14));
        b.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 7));
        return b;
    }

    /** Blue-filled primary button (Stop / Undo in the overlay). */
    static Button blueButton(Context c, String label, int sp) {
        Button b = pillButton(c, label, sp);
        GradientDrawable d = new GradientDrawable();
        d.setColor(BLUE);
        d.setCornerRadius(dp(c, 14));
        b.setBackground(d);
        b.setTextColor(Color.WHITE);
        return b;
    }

    /** Switch with the Calm Dark blue track when on. */
    static Switch blueSwitch(Context c) {
        Switch s = new Switch(c);
        int[][] states = {{android.R.attr.state_checked}, {}};
        s.setTrackTintList(new ColorStateList(states,
                new int[]{BLUE, Color.rgb(58, 58, 64)}));
        s.setThumbTintList(new ColorStateList(states,
                new int[]{Color.WHITE, Color.rgb(200, 200, 205)}));
        return s;
    }

    /** Dot A logo mark: white geometric A, blue dot crossbar, dark square. */
    static class DotAView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean transparent;
        DotAView(Context c) { this(c, false); }
        /** transparent=true: logo mark only, no square (T1 settings row). */
        DotAView(Context c, boolean transparent) {
            super(c);
            this.transparent = transparent;
        }
        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (!transparent) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(SURFACE);
                canvas.drawRoundRect(new RectF(0, 0, w, h), w * 0.24f, w * 0.24f, paint);
            }
            drawA(canvas, w, h, 0, 0);
        }
        void drawA(Canvas canvas, float w, float h, float x0, float y0) {
            paint.setColor(Color.WHITE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(w * 0.115f);
            canvas.drawLine(x0 + w * 0.26f, y0 + h * 0.78f,
                    x0 + w * 0.485f, y0 + h * 0.24f, paint);
            canvas.drawLine(x0 + w * 0.74f, y0 + h * 0.78f,
                    x0 + w * 0.515f, y0 + h * 0.24f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BLUE);
            canvas.drawCircle(x0 + w * 0.5f, y0 + h * 0.60f, w * 0.07f, paint);
        }
    }

    /**
     * Floating button: dark Calm Dark disc, white Dot A, tiny FA/EN label
     * showing the dictation language. Long-press switches language.
     */
    static class FloatingButtonView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String langCode = "FA";
        FloatingButtonView(Context c) { super(c); }
        void setLangCode(String code) { langCode = code; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(242, 28, 28, 31));
            canvas.drawCircle(cx, cy, r * 0.96f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.5f, r * 0.04f));
            paint.setColor(HAIRLINE);
            canvas.drawCircle(cx, cy, r * 0.96f, paint);
            // Dot A, shifted up to leave room for the FA/EN label.
            float w = r * 0.95f, x0 = cx - w / 2f, y0 = cy - w / 2f - r * 0.16f;
            paint.setColor(Color.WHITE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(w * 0.13f);
            canvas.drawLine(x0 + w * 0.24f, y0 + w * 0.80f,
                    x0 + w * 0.485f, y0 + w * 0.20f, paint);
            canvas.drawLine(x0 + w * 0.76f, y0 + w * 0.80f,
                    x0 + w * 0.515f, y0 + w * 0.20f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BLUE);
            canvas.drawCircle(cx, y0 + w * 0.62f, w * 0.085f, paint);
            // Tiny language label.
            paint.setColor(MUTED);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(r * 0.34f);
            canvas.drawText(langCode, cx, cy + r * 0.72f, paint);
        }
    }

    /** Calm Dark record button: solid blue circle, white mic / stop square. */
    static class MicButton extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean rec = false;
        MicButton(Context c) { super(c); setClickable(true); }
        void setRecording(boolean r) { rec = r; invalidate(); }
        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float r = Math.min(cx, cy);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(BLUE);
            canvas.drawCircle(cx, cy, r * 0.96f, paint);
            if (rec) {
                paint.setColor(Color.WHITE);
                float s = r * 0.26f;
                canvas.drawRoundRect(new RectF(cx - s, cy - s, cx + s, cy + s),
                        dp(getContext(), 5), dp(getContext(), 5), paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(2f, dp(getContext(), 2)));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(Color.WHITE);
                float mw = r * 0.17f, top = cy - r * 0.38f, bot = cy + r * 0.12f;
                canvas.drawRoundRect(new RectF(cx - mw, top, cx + mw, bot), mw, mw, paint);
                RectF arc = new RectF(cx - r * 0.32f, cy - r * 0.26f,
                        cx + r * 0.32f, cy + r * 0.32f);
                canvas.drawArc(arc, 15, 150, false, paint);
                canvas.drawLine(cx, cy + r * 0.32f, cx, cy + r * 0.46f, paint);
                canvas.drawLine(cx - r * 0.16f, cy + r * 0.46f,
                        cx + r * 0.16f, cy + r * 0.46f, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }

    /** Rolling amplitude bars in Calm Dark blue/grey. */
    static class WaveformView extends View {
        private final int bars;
        private final float[] vals;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        WaveformView(Context c) { this(c, 44); }
        WaveformView(Context c, int bars) {
            super(c);
            this.bars = bars;
            this.vals = new float[bars];
            idle();
        }
        void push(float amp) {
            System.arraycopy(vals, 1, vals, 0, bars - 1);
            vals[bars - 1] = Math.max(0.05f, Math.min(1f, amp));
            invalidate();
        }
        void idle() {
            for (int i = 0; i < bars; i++)
                vals[i] = 0.10f + 0.06f * (float) Math.abs(Math.sin(i * 0.7));
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), cy = h / 2f;
            float slot = w / bars;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(dp(getContext(), 3), slot * 0.45f));
            for (int i = 0; i < bars; i++) {
                paint.setColor(i >= bars - 6 ? BLUE : Color.rgb(90, 90, 100));
                float half = Math.max(dp(getContext(), 3),
                        vals[i] * (h / 2f - dp(getContext(), 4)));
                float x = slot * i + slot / 2f;
                canvas.drawLine(x, cy - half, x, cy + half, paint);
            }
        }
    }
}
