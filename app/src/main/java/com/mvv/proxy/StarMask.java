package com.mvv.proxy;

import android.graphics.Rect;
import android.text.method.TransformationMethod;
import android.view.View;

import java.util.Arrays;

/** Показывает при вводе пароля только звёздочки (без подсветки последнего символа). */
final class StarMask implements TransformationMethod {
    @Override public CharSequence getTransformation(CharSequence source, View view) {
        return new Masked(source);
    }

    @Override public void onFocusChanged(View view, CharSequence sourceText, boolean focused,
                                         int direction, Rect previouslyFocusedRect) { }

    private static final class Masked implements CharSequence {
        private final CharSequence src;
        Masked(CharSequence s) { src = s; }
        @Override public int length() { return src.length(); }
        @Override public char charAt(int index) { return '*'; }
        @Override public CharSequence subSequence(int start, int end) { return new Masked(src.subSequence(start, end)); }
        @Override public String toString() {
            char[] c = new char[src.length()];
            Arrays.fill(c, '*');
            return new String(c);
        }
    }
}
