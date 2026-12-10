package com.mvv.proxy;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

/** Единый стиль приложения. */
final class Ui {
    private Ui() {}

    // Midnight palette: deep navy surfaces with a restrained cool-blue accent.
    static final int BG_TOP = 0xFF071321, BG_BOTTOM = 0xFF0B1B2E;
    static final int CARD = 0xFF10243A, FIELD = 0xFF0A192B, LINE = 0xFF203B56;
    static final int TEXT = 0xFFEAF3FB, MUTED = 0xFFA6B9CC, HINT = 0xFF718BA4;
    static final int GREEN = 0xFF63C7F2, AMBER = 0xFFF2C66D, RED = 0xFFFF7185;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(Context c, int fill, int radiusDp, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeDp > 0) g.setStroke(dp(c, strokeDp), strokeColor);
        return g;
    }

    /** Фон с эффектом нажатия. */
    static Drawable ripple(Context c, Drawable content, int radiusDp) {
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(dp(c, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, mask);
    }

    static TextView text(Context c, String t, int sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return v;
    }

    static TextView label(Context c, String t) {
        TextView v = text(c, t, 12, MUTED, false);
        v.setLetterSpacing(0.04f);
        v.setPadding(0, dp(c, 14), 0, dp(c, 6));
        return v;
    }

    static EditText field(Context c, String hint, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(inputType);
        e.setSingleLine(true);
        e.setTextSize(15);
        e.setTextColor(TEXT);
        e.setHintTextColor(HINT);
        e.setBackground(shape(c, FIELD, 12, LINE, 1));
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        return e;
    }

    static int urlInput() {
        return InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
    }

    private static Button base(Context c, String text, int sp) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(sp);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        b.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        return b;
    }

    static Button primary(Context c, String text, int sp) {
        Button b = base(c, text, sp);
        b.setTextColor(BG_TOP);
        b.setBackground(ripple(c, shape(c, GREEN, 14, 0, 0), 14));
        return b;
    }

    static Button ghost(Context c, String text, int color) {
        Button b = base(c, text, 14);
        b.setTextColor(color);
        b.setBackground(ripple(c, shape(c, Color.TRANSPARENT, 14, (color & 0x00FFFFFF) | 0x66000000, 1), 14));
        return b;
    }

    /** Диалог в стиле приложения (вместо системного AlertDialog). */
    static Dialog dialog(Activity a, View content) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv = new ScrollView(a);
        sv.setBackground(shape(a, CARD, 22, LINE, 1));
        sv.addView(content);
        d.setContentView(sv);
        d.setCanceledOnTouchOutside(true);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.92f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            copySecure(a, w);
        }
        return d;
    }

    /** Поле пароля: при вводе показываются только звёздочки, автозаполнение и подсказки отключены. */
    static EditText password(Context c, String hint) {
        EditText e = field(c, hint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTransformationMethod(new StarMask());   // после field(): setSingleLine сбрасывает маскировку
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return e;
    }

    /** Высокое окно (список) без прокрутки-обёртки. */
    static Dialog sheet(Activity a, View content) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        content.setBackground(shape(a, CARD, 22, LINE, 1));
        d.setContentView(content);
        d.setCanceledOnTouchOutside(true);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (a.getResources().getDisplayMetrics().widthPixels * 0.94f),
                    (int) (a.getResources().getDisplayMetrics().heightPixels * 0.82f));
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            copySecure(a, w);
        }
        return d;
    }

    /** Если в приложении включена защита от скриншотов — распространяем её и на диалоги. */
    private static void copySecure(Activity a, Window w) {
        if ((a.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0) {
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }
}
