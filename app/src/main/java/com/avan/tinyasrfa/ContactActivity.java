package com.avan.tinyasrfa;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Contact page for Avan Samani, opened from the footer name. Calm Dark. */
public class ContactActivity extends Activity {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setLayoutDirection(L.layoutDir(this));
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(L.layoutDir(this));
        root.setPadding(dp(26), dp(22), dp(26), dp(20));
        root.setBackgroundColor(Ui.BG);

        TextView back = text(L.s(this, "back"), 16, Ui.BLUE, false);
        back.setPadding(dp(24), dp(6), dp(24), dp(18));
        back.setClickable(true);
        back.setOnClickListener(v -> finish());
        root.addView(back);

        TextView name = text("Avan Samani", 32, Ui.TEXT, true);
        root.addView(name);

        TextView bio = text(L.s(this, "bio"), 14, Ui.MUTED, false);
        bio.setLineSpacing(0, 1.5f);
        bio.setPadding(0, dp(10), 0, dp(28));
        root.addView(bio);

        root.addView(row(L.s(this, "email"), "avann.elt@gmail.com",
                "mailto:avann.elt@gmail.com"));
        root.addView(row(L.s(this, "instagram"), "@avands",
                "https://instagram.com/avands"));
        root.addView(row(L.s(this, "whatsapp"), "avands",
                "https://wa.me/avands"));
        root.addView(row(L.s(this, "telegram"), "@avanelt",
                "https://t.me/avanelt"));

        TextView spacer = text("", 12, Ui.MUTED, false);
        root.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView version = text(L.fa(this) ? "آوان‌آوا ۱.۶" : "AvanAva 1.6",
                12, Ui.MUTED, false);
        version.setGravity(Gravity.CENTER);
        root.addView(version);

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.MATCH_PARENT));
        setContentView(sc);
    }

    private View row(String label, String value, String url) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(18), dp(17), dp(18), dp(17));
        item.setBackground(Ui.surfaceBg(this, 16));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(label, 12, Ui.MUTED, true));
        TextView val = text(value, 17, Ui.TEXT, false);
        val.setTextDirection(View.TEXT_DIRECTION_LTR);
        val.setGravity(Gravity.START);
        texts.addView(val);
        item.addView(texts, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        item.addView(text(L.chevron(this), 22, Ui.MUTED, false));

        item.setClickable(true);
        item.setOnClickListener(v -> open(url, value));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(12);
        item.setLayoutParams(p);
        return item;
    }

    private void open(String url, String fallbackCopy) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("AvanAva", fallbackCopy));
            Toast.makeText(this, String.format(L.s(this, "copied_value"), fallbackCopy),
                    Toast.LENGTH_SHORT).show();
        }
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Ui.uiFont(this, bold));
        return t;
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
}
