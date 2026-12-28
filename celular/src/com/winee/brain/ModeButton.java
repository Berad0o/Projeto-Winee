package com.winee.brain;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** A small square with a drawing: the moon, or an angry red-haired face. It glows while its mode is on. */
final class ModeButton extends View {
    private final boolean moon;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean on;

    ModeButton(Context c, boolean moon) {
        super(c);
        this.moon = moon;
        setClickable(true);
        describe();
    }

    void show(boolean on) {
        if (this.on == on) return;
        this.on = on;
        describe();
        invalidate();
    }

    private void describe() {
        setContentDescription((moon ? "Modo Noturno, " : "Modo Fúria, ") + (on ? "ligado" : "desligado"));
    }

    @Override protected void onDraw(Canvas c) {
        float s = getWidth(), line = s * 0.025f;
        int glow = moon ? 0xFFFFE9A0 : 0xFFFF3B1F;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF120B2E);
        c.drawRoundRect(line, line, s - line, s - line, s * 0.18f, s * 0.18f, p);
        if (on) {
            p.setShader(new RadialGradient(s / 2, s / 2, s * 0.52f, new int[]{glow & 0x00FFFFFF | 0xB0000000,
                    glow & 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(line, line, s - line, s - line, s * 0.18f, s * 0.18f, p);
            p.setShader(null);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(line * (on ? 1.8f : 1));
        p.setColor(on ? glow : 0xFF6A3DFF);
        c.drawRoundRect(line, line, s - line, s - line, s * 0.18f, s * 0.18f, p);
        p.setStyle(Paint.Style.FILL);
        int layer = on ? -1 : c.saveLayerAlpha(0, 0, s, s, 110);
        if (moon) moon(c, s); else face(c, s);
        if (layer >= 0) c.restoreToCount(layer);
    }

    private void moon(Canvas c, float s) {
        Path full = new Path(), bite = new Path();
        full.addCircle(s * 0.48f, s * 0.5f, s * 0.27f, Path.Direction.CW);
        bite.addCircle(s * 0.61f, s * 0.42f, s * 0.23f, Path.Direction.CW);
        full.op(bite, Path.Op.DIFFERENCE);
        p.setColor(on ? 0xFFFFF4C8 : 0xFFE4DEFF);
        c.drawPath(full, p);
    }

    /** After the profile picture: orange hair over one side, pale face, red eyes, and very cross. */
    private void face(Canvas c, float s) {
        Path q = new Path();
        p.setColor(0xFFC8380F);                                       // the hair behind
        q.moveTo(s * 0.50f, s * 0.10f);
        q.cubicTo(s * 0.92f, s * 0.08f, s * 0.90f, s * 0.55f, s * 0.86f, s * 0.90f);
        q.lineTo(s * 0.14f, s * 0.90f);
        q.cubicTo(s * 0.10f, s * 0.55f, s * 0.08f, s * 0.08f, s * 0.50f, s * 0.10f);
        c.drawPath(q, p);
        p.setColor(0xFFF1DFC4);                                       // the face
        q.rewind();
        q.moveTo(s * 0.25f, s * 0.34f);
        q.lineTo(s * 0.75f, s * 0.34f);
        q.cubicTo(s * 0.77f, s * 0.62f, s * 0.68f, s * 0.76f, s * 0.50f, s * 0.86f);
        q.cubicTo(s * 0.32f, s * 0.76f, s * 0.23f, s * 0.62f, s * 0.25f, s * 0.34f);
        c.drawPath(q, p);
        for (int side = -1; side <= 1; side += 2) {
            float x = s * (0.5f + side * 0.13f);
            p.setColor(0xFFFFFFFF);
            c.drawOval(x - s * 0.085f, s * 0.49f, x + s * 0.085f, s * 0.60f, p);
            p.setColor(0xFFE8200C);
            c.drawCircle(x, s * 0.545f, s * 0.045f, p);
            p.setColor(0xFF120604);
            c.drawCircle(x, s * 0.545f, s * 0.018f, p);
            q.rewind();                                               // the brow, down towards the nose
            q.moveTo(s * (0.5f + side * 0.035f), s * 0.52f);
            q.lineTo(s * (0.5f + side * 0.25f), s * 0.41f);
            q.lineTo(s * (0.5f + side * 0.24f), s * 0.475f);
            q.lineTo(s * (0.5f + side * 0.045f), s * 0.565f);
            q.close();
            c.drawPath(q, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(s * 0.035f);
        p.setColor(0xFF8A1A12);
        q.rewind();                                                   // the mouth
        q.moveTo(s * 0.41f, s * 0.735f);
        q.quadTo(s * 0.50f, s * 0.665f, s * 0.59f, s * 0.735f);
        c.drawPath(q, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFF4581C);                                       // the fringe
        q.rewind();
        q.moveTo(s * 0.60f, s * 0.13f);
        q.cubicTo(s * 0.30f, s * 0.08f, s * 0.14f, s * 0.28f, s * 0.17f, s * 0.62f);
        q.cubicTo(s * 0.24f, s * 0.44f, s * 0.42f, s * 0.42f, s * 0.60f, s * 0.13f);
        c.drawPath(q, p);
        q.rewind();
        q.moveTo(s * 0.55f, s * 0.13f);
        q.cubicTo(s * 0.80f, s * 0.10f, s * 0.88f, s * 0.34f, s * 0.83f, s * 0.66f);
        q.cubicTo(s * 0.80f, s * 0.44f, s * 0.64f, s * 0.40f, s * 0.55f, s * 0.13f);
        c.drawPath(q, p);
    }
}
