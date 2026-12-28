package com.winee.brain;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/** Black screen with a faint clock that changes place every minute, so nothing is burnt into the display. */
final class Rest extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();
    private float x = 0.5f, y = 0.4f;

    Rest(Context c) {
        super(c);
        setBackgroundColor(0xFF000000);
        setClickable(true);
        p.setTextAlign(Paint.Align.CENTER);
    }

    void move() {
        x = 0.3f + 0.4f * random.nextFloat();
        y = 0.15f + 0.7f * random.nextFloat();
        invalidate();
    }

    private static boolean fury() { BrainService b = BrainService.current; return b != null && b.fury(); }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, cx = getWidth() * x, cy = getHeight() * y;
        p.setColor(fury() ? 0xFF6E2A24 : 0xFF5A5470);
        p.setTextSize(44 * d);
        c.drawText(new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date()), cx, cy, p);
        BrainService b = BrainService.current;
        p.setTextSize(13 * d);
        if (b != null && b.night()) c.drawText("modo noturno", cx, cy + 44 * d, p);
        c.drawText(b == null ? "Winee parada" : b.onlyThere() != null ? "ouvindo pelo " + BrainService.place(b.onlyThere().id)
                : b.muted() ? "microfone desligado. Diga “Winee On”" : "ouvindo", cx, cy + 24 * d, p);
    }
}
