package com.mvv.proxy;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

/** Круглая кнопка питания: пульсирующие кольца при включении, вращающаяся дуга при подключении. */
final class PowerButton extends View {
    static final int OFF = 0, CONNECTING = 1, ON = 2;
    private static final int C_OFF = 0xFF6B7499, C_ON = 0xFF63C7F2, C_BUSY = 0xFFF2C66D;

    private final Paint face = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final float d;

    private int state = OFF;
    private float pulse, spin, colorT, press = 1f;
    private float cx, cy, r;
    private LinearGradient faceGradient;
    private ValueAnimator pulseAnim, spinAnim, colorAnim, pressAnim;

    PowerButton(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        glow.setStyle(Paint.Style.FILL);
        setClickable(true);
        setContentDescription("Включить или выключить прокси");
    }

    int getState() { return state; }

    void setState(int s) {
        if (s == state) return;
        state = s;
        if (colorAnim != null) colorAnim.cancel();
        colorAnim = ValueAnimator.ofFloat(colorT, s == ON ? 1f : 0f);
        colorAnim.setDuration(450);
        colorAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                colorT = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        colorAnim.start();
        updateLoops();
        invalidate();
    }

    private void updateLoops() {
        if (state == OFF) {
            if (pulseAnim != null) pulseAnim.cancel();
            if (spinAnim != null) spinAnim.cancel();
            return;
        }
        if (pulseAnim == null) {
            pulseAnim = ValueAnimator.ofFloat(0f, 1f);
            pulseAnim.setDuration(2200);
            pulseAnim.setRepeatCount(ValueAnimator.INFINITE);
            pulseAnim.setInterpolator(new LinearInterpolator());
            pulseAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    pulse = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
        }
        if (!pulseAnim.isRunning()) pulseAnim.start();

        if (state == CONNECTING) {
            if (spinAnim == null) {
                spinAnim = ValueAnimator.ofFloat(0f, 360f);
                spinAnim.setDuration(1000);
                spinAnim.setRepeatCount(ValueAnimator.INFINITE);
                spinAnim.setInterpolator(new LinearInterpolator());
                spinAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator a) {
                        spin = (Float) a.getAnimatedValue();
                        invalidate();
                    }
                });
            }
            if (!spinAnim.isRunning()) spinAnim.start();
        } else if (spinAnim != null) {
            spinAnim.cancel();
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (state != OFF) updateLoops();
    }

    @Override protected void onDetachedFromWindow() {
        if (pulseAnim != null) pulseAnim.cancel();
        if (spinAnim != null) spinAnim.cancel();
        if (colorAnim != null) colorAnim.cancel();
        if (pressAnim != null) pressAnim.cancel();
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        cx = w / 2f;
        cy = h / 2f;
        r = Math.min(w, h) * 0.30f;
        faceGradient = new LinearGradient(cx, cy - r, cx, cy + r, 0xFF1B3852, 0xFF091827, Shader.TileMode.CLAMP);
    }

    private int stateColor() {
        if (state == CONNECTING) return C_BUSY;
        return (Integer) argb.evaluate(colorT, C_OFF, C_ON);
    }

    private static int alpha(int color, int a) {
        a = Math.max(0, Math.min(255, a));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    @Override protected void onDraw(Canvas canvas) {
        int color = stateColor();
        canvas.save();
        canvas.scale(press, press, cx, cy);

        float strength = state == CONNECTING ? 0.6f : colorT;
        if (strength > 0.01f) {
            float breath = 0.8f + 0.2f * (float) Math.sin(pulse * 2 * Math.PI);
            for (int i = 7; i >= 1; i--) {
                glow.setColor(alpha(color, (int) (strength * 20 * breath)));
                canvas.drawCircle(cx, cy, r * (1f + 0.08f * i), glow);
            }
        }

        if (state != OFF) {
            line.setStrokeWidth(d * 2);
            for (int k = 0; k < 2; k++) {
                float p = (pulse + k * 0.5f) % 1f;
                line.setColor(alpha(color, (int) ((1f - p) * 120)));
                canvas.drawCircle(cx, cy, r * (1.12f + 0.6f * p), line);
            }
        }

        face.setShader(faceGradient);
        canvas.drawCircle(cx, cy, r, face);

        line.setColor(color);
        line.setStrokeWidth(d * 4);
        canvas.drawCircle(cx, cy, r - d * 2, line);

        if (state == CONNECTING) {
            float rr = r + d * 12;
            rect.set(cx - rr, cy - rr, cx + rr, cy + rr);
            line.setColor(C_BUSY);
            canvas.drawArc(rect, spin, 90, false, line);
            canvas.drawArc(rect, spin + 180, 90, false, line);
        }

        float ir = r * 0.36f;
        line.setColor(color);
        line.setStrokeWidth(r * 0.09f);
        rect.set(cx - ir, cy - ir, cx + ir, cy + ir);
        canvas.drawArc(rect, 310, 280, false, line);
        canvas.drawLine(cx, cy - ir * 1.15f, cx, cy - ir * 0.1f, line);

        canvas.restore();
    }

    private void animatePress(float to) {
        if (pressAnim != null) pressAnim.cancel();
        pressAnim = ValueAnimator.ofFloat(press, to);
        pressAnim.setDuration(130);
        pressAnim.setInterpolator(new DecelerateInterpolator());
        pressAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                press = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        pressAnim.start();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float dx = e.getX() - cx, dy = e.getY() - cy;
                if (dx * dx + dy * dy > r * r * 1.7f) return false;   // только круг и немного вокруг
                animatePress(0.93f);
                return true;
            }
            case MotionEvent.ACTION_UP:
                animatePress(1f);
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                animatePress(1f);
                return true;
            default:
                return true;
        }
    }

    @Override public boolean performClick() { return super.performClick(); }
}
