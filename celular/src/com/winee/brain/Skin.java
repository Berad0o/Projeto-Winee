package com.winee.brain;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

/** The colours of the moment: violet, red in fury mode, nearly black at night. The app for other phones uses it too. */
final class Skin {
    static final Skin USUAL = new Skin(0xFF06040F, 0xFF120B2E, 0xFF6A3DFF, 0xFFE4DEFF, 0xFF9A8FD0, 0xFF21E08A, 0xFFB0405A),
            RED = new Skin(0xFF170204, 0xFF360A0E, 0xFFFF3B2A, 0xFFFFE3DE, 0xFFD9928B, 0xFFFF7A45, 0xFF7A2A2A),
            BLACK = new Skin(0xFF000000, 0xFF060508, 0xFF403765, 0xFFA8A2BC, 0xFF787290, 0xFF1C6B48, 0xFF4A2630),
            BLACK_RED = new Skin(0xFF000000, 0xFF0C0203, 0xFF8A2018, 0xFFC09490, 0xFF8C6561, 0xFF8A4526, 0xFF451A1A);
    static volatile Skin now = USUAL;

    final int back, panel, accent, text, dim, ears, off;

    private Skin(int back, int panel, int accent, int text, int dim, int ears, int off) {
        this.back = back; this.panel = panel; this.accent = accent; this.text = text; this.dim = dim; this.ears = ears; this.off = off;
    }

    static Skin of(boolean night, boolean fury) { return night ? fury ? BLACK_RED : BLACK : fury ? RED : USUAL; }

    /** What a view is, told once when it is made; its colours follow from that. */
    enum Role { BACK, PANEL, BUTTON, TEXT, DIM, ACCENT }

    static <V extends View> V as(V v, Role r) { v.setTag(r); now.dress(v); return v; }

    private void dress(View v) {
        if (!(v.getTag() instanceof Role)) return;
        Role r = (Role) v.getTag();
        if (r == Role.BACK) v.setBackgroundColor(back);
        if (r == Role.PANEL || r == Role.BUTTON) {
            float d = v.getResources().getDisplayMetrics().density;
            GradientDrawable g = new GradientDrawable();
            g.setColor(panel);
            g.setCornerRadius((r == Role.PANEL ? 14 : 8) * d);
            if (r == Role.BUTTON) g.setStroke(Math.round(d), accent);
            v.setBackground(g);
        }
        if (v instanceof TextView) {
            ((TextView) v).setTextColor(r == Role.DIM ? dim : r == Role.ACCENT ? accent : text);
            if (v instanceof EditText) {
                ((EditText) v).setHintTextColor(dim);
                if (r == Role.TEXT) v.setBackgroundTintList(ColorStateList.valueOf(accent));
            }
        }
        v.invalidate();
    }

    /** The whole screen at once. */
    void wear(Activity a, View root) {
        now = this;
        a.getWindow().setStatusBarColor(back);
        a.getWindow().setNavigationBarColor(back);
        tree(root);
    }

    private void tree(View v) {
        dress(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) tree(((ViewGroup) v).getChildAt(i));
        else v.invalidate();
    }
}
