package com.winee.brain;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** The core of the HUD, small: still while it waits, moving while it works. The app for other phones uses it too. */
final class Orb extends View {
    static final int OFF = 0xFFB0405A, EARS = 0xFF21E08A;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int col = 0xFF6A3DFF;
    private boolean moving, fast;

    Orb(Context c) { super(c); }

    void show(int colour, boolean moving, boolean fast) {
        col = colour;
        this.moving = moving;
        this.fast = fast;
        invalidate();
    }

    @SuppressLint("DrawAllocation")
    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Math.min(cx, cy) * 0.92f;
        double t = System.currentTimeMillis() % 100000 / 1000.0;
        float pulse = moving ? (float) (0.5 + 0.08 * Math.sin(t * (fast ? 9 : 4))) : 0.42f;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy, r * pulse * 1.5f,
                new int[]{Color.WHITE, col, col & 0x00FFFFFF}, new float[]{0, 0.35f, 1}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r * pulse * 1.5f, p);
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(col);
        float turn = moving ? (float) (t * 40 % 360) : 0;
        for (int ring = 0; ring < 2; ring++) {
            p.setStrokeWidth(r * (ring == 0 ? 0.03f : 0.015f));
            float q = r * (ring == 0 ? 0.96f : 0.82f);
            for (int i = 0; i < 6; i++)
                c.drawArc(cx - q, cy - q, cx + q, cy + q, i * 60 + (ring == 0 ? turn : -turn), 42, false, p);
        }
        if (moving) postInvalidateDelayed(33);              // at rest it costs nothing
    }
}
