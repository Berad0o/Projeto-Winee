package com.winee.brain;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Whole-screen pages: the notes, the day's use and the hours of night mode. The app for other phones uses them too. */
final class Panels {
    private Panels() { }

    // ── the page itself ─────────────────────────────────────────────────────

    private static final class Page extends Dialog {
        final LinearLayout body;
        final LinearLayout bar;
        final ScrollView scroll;

        Page(Activity a, String title, String back) {
            super(a, android.R.style.Theme_DeviceDefault_NoActionBar);
            LinearLayout all = Skin.as(column(a), Skin.Role.BACK);
            all.setPadding(dp(a, 18), dp(a, 14), dp(a, 18), dp(a, 10));
            bar = new LinearLayout(a);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            Button b = button(a, back);
            b.setOnClickListener(v -> dismiss());
            bar.addView(b, new LinearLayout.LayoutParams(dp(a, 84), dp(a, 44)));
            TextView t = text(a, title, 20, Skin.Role.TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setPadding(dp(a, 14), 0, dp(a, 8), 0);
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            all.addView(bar);
            body = column(a);
            body.setPadding(0, dp(a, 12), 0, dp(a, 24));
            scroll = new ScrollView(a);
            scroll.addView(body);
            all.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            setContentView(all);
            getWindow().setStatusBarColor(Skin.now.back);
            getWindow().setNavigationBarColor(Skin.now.back);
        }

        void action(String text, View.OnClickListener l) {
            Button b = button(getContext(), text);
            b.setOnClickListener(l);
            bar.addView(b, new LinearLayout.LayoutParams(dp(getContext(), 84), dp(getContext(), 44)));
        }
    }

    // ── the notes ───────────────────────────────────────────────────────────

    interface Notes {
        /** Paths as in the vault. */
        List<String> pages();
        String read(String path);
        /** What the buttons do; null where the notes are only read. */
        Runnable create();
        Runnable edit(String path);
    }

    static void notes(Activity a, Notes notes) {
        Page p = new Page(a, "Minhas Memórias", "Fechar");
        if (notes.create() != null) p.action("Nova", v -> { p.dismiss(); notes.create().run(); });
        List<String> pages = notes.pages();
        if (pages.isEmpty()) {
            p.body.addView(text(a, "Ainda não há nada guardado. Conte algo sobre você, ou peça para anotar em uma lista.", 16, Skin.Role.DIM));
            p.show();
            return;
        }
        Map<String, String> texts = new LinkedHashMap<>();
        for (String path : pages) texts.put(path, notes.read(path));
        LinearLayout cards = column(a);
        if (pages.size() > 4) {
            EditText find = Skin.as(new EditText(a), Skin.Role.TEXT);
            find.setHint("Procurar nas memórias");
            find.setTextSize(16);
            find.setSingleLine();
            find.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int i, int n, int m) { }
                @Override public void onTextChanged(CharSequence s, int i, int n, int m) { }
                @Override public void afterTextChanged(Editable s) { cards(a, cards, notes, texts, plain(s.toString()).trim()); }
            });
            p.body.addView(find, new LinearLayout.LayoutParams(-1, dp(a, 52)));
        }
        p.body.addView(cards);
        cards(a, cards, notes, texts, "");
        p.show();
    }

    private static void cards(Activity a, LinearLayout into, Notes notes, Map<String, String> texts, String wanted) {
        into.removeAllViews();
        String last = null;
        for (Map.Entry<String, String> e : texts.entrySet()) {
            String path = e.getKey(), name = title(path), group = group(path);
            if (!wanted.isEmpty() && !plain(name + " " + e.getValue()).contains(wanted)) continue;
            if (!group.equals(last)) {
                TextView g = text(a, last = group, 13, Skin.Role.DIM);
                g.setTypeface(Typeface.DEFAULT_BOLD);
                g.setPadding(dp(a, 4), dp(a, 18), 0, dp(a, 6));
                into.addView(g);
            }
            LinearLayout card = Skin.as(column(a), Skin.Role.PANEL);
            card.setPadding(dp(a, 16), dp(a, 13), dp(a, 16), dp(a, 13));
            TextView t = text(a, name, 17, Skin.Role.TEXT);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(t);
            String some = preview(e.getValue());
            if (!some.isEmpty()) {
                TextView s = text(a, some, 14, Skin.Role.DIM);
                s.setMaxLines(2);
                s.setEllipsize(TextUtils.TruncateAt.END);
                s.setPadding(0, dp(a, 3), 0, 0);
                card.addView(s);
            }
            card.setOnClickListener(v -> page(a, notes, texts, path));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.bottomMargin = dp(a, 8);
            into.addView(card, p);
        }
        if (last == null) into.addView(text(a, "Nada com essas palavras.", 15, Skin.Role.DIM));
    }

    private static void page(Activity a, Notes notes, Map<String, String> texts, String path) {
        Page p = new Page(a, title(path), "Voltar");
        Runnable edit = notes.edit(path);
        if (edit != null) p.action("Editar", v -> { p.dismiss(); edit.run(); });
        LinearLayout card = Skin.as(column(a), Skin.Role.PANEL);
        card.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 16));
        String body = texts.containsKey(path) ? texts.get(path) : notes.read(path);
        write(a, card, body, title(path), to -> {
            for (String other : texts.keySet()) if (plain(title(other)).equals(plain(to))) { page(a, notes, texts, other); return; }
        });
        p.body.addView(card);
        p.show();
    }

    /** "03-Perfis/Ana/Listas de Ana.md" is "Listas de Ana", in "Perfis". */
    private static String title(String path) { return path.substring(path.lastIndexOf('/') + 1).replaceAll("\\.md$", ""); }

    private static String group(String path) {
        int cut = path.indexOf('/');
        String g = cut < 0 ? "Geral" : path.substring(0, cut).replaceAll("^\\d+-", "");
        return g.equals("Wiki") ? "Páginas" : g.equals("Indice") ? "Índice" : g;
    }

    private static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static final Pattern MARK = Pattern.compile("\\*\\*(.+?)\\*\\*|\\[\\[([^\\]|]+)(?:\\|([^\\]]+))?]]|\\[([^\\]]+)]\\(([^)]*)\\)|`([^`]+)`|\\*\\(([\\d/]+)\\)\\*|\\*([^*\\s][^*]*)\\*");

    private static String clean(String text) {
        return text.replace("\r", "").replaceFirst("(?s)^---\n.*?\n---\n", "").replaceAll("(?s)<!--.*?-->|%%.*?%%", "");
    }

    private static String preview(String text) {
        for (String l : clean(text).split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.matches("^(#|\\||```|---).*")) continue;
            Matcher m = MARK.matcher(l.replaceAll("^([-*>]|\\d+\\.)\\s+(\\[.] )?", ""));
            StringBuffer b = new StringBuffer();
            while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(m.group(7) != null ? ""
                    : first(m.group(1), m.group(3), m.group(2), m.group(4), m.group(6), m.group(8))));
            return m.appendTail(b).toString().trim();
        }
        return "";
    }

    private static String first(String... all) { for (String s : all) if (s != null) return s; return ""; }

    private interface Go { void to(String page); }

    /** The page as it is read in Obsidian, not as it is typed. */
    private static void write(Context c, LinearLayout into, String text, String title, Go go) {
        boolean code = false;
        StringBuilder para = new StringBuilder();
        List<String> lines = new ArrayList<>(java.util.Arrays.asList(clean(text).split("\n", -1)));
        lines.add("");
        for (String raw : lines) {
            String l = raw.trim();
            if (l.startsWith("```")) { code = !code; continue; }
            boolean head = l.matches("#{1,6}\\s.*"), item = l.matches("([-*]|\\d+\\.)\\s.*"), quote = l.startsWith(">"), table = l.startsWith("|");
            boolean plain = !code && !l.isEmpty() && !head && !item && !quote && !table && !l.matches("-{3,}");
            if (plain) { para.append(para.length() > 0 ? " " : "").append(l); continue; }
            if (para.length() > 0) { add(c, into, marked(c, para.toString(), go), 16, 0, 6, false); para.setLength(0); }
            if (code) { TextView t = add(c, into, raw, 13, 0, 0, false); t.setTypeface(Typeface.MONOSPACE); continue; }
            if (l.isEmpty()) continue;
            if (head) {
                int level = l.indexOf(' ');
                String h = l.substring(level).trim();
                if (level == 1 && plain(h).equals(plain(title))) continue;      // already at the top of the screen
                TextView t = add(c, into, marked(c, h, go), level == 1 ? 21 : level == 2 ? 18 : 16, 0, level < 3 ? 18 : 12, true);
                if (level > 1) Skin.as(t, Skin.Role.TEXT);
                if (level < 3) {
                    View line = new View(c);
                    line.setBackgroundColor(Skin.now.accent & 0x00FFFFFF | 0x80000000);
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(c, 1));
                    p.setMargins(0, dp(c, 4), 0, dp(c, 2));
                    into.addView(line, p);
                }
            } else if (item) {
                int deep = (raw.length() - raw.replaceFirst("^\\s+", "").length() + 1) / 2;
                String rest = l.replaceFirst("^([-*]|\\d+\\.)\\s+", ""), dot = Character.isDigit(l.charAt(0)) ? l.replaceFirst("\\s.*", "") : "•";
                if (rest.matches("\\[[ xX]]\\s.*")) { dot = rest.charAt(1) == ' ' ? "☐" : "☑"; rest = rest.substring(4); }
                LinearLayout row = new LinearLayout(c);
                TextView d = text(c, dot, 16, Skin.Role.ACCENT);
                row.addView(d, new LinearLayout.LayoutParams(dp(c, dot.length() > 2 ? 30 : 20), -2));
                TextView t = body(c, marked(c, rest, go), 16);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                row.setPadding(dp(c, 14 * Math.min(deep, 4)), dp(c, 7), 0, 0);
                into.addView(row);
            } else if (table) {
                if (l.matches("[|:\\-\\s]+")) continue;
                add(c, into, marked(c, l.replaceAll("^\\||\\|$", "").trim().replaceAll("\\s*\\|\\s*", "   ·   "), go), 15, 0, 7, false);
            } else if (quote) {
                TextView t = add(c, into, marked(c, l.replaceFirst("^>\\s?(\\[!\\w+])?\\s*", ""), go), 15, 14, 6, false);
                Skin.as(t, Skin.Role.DIM);
            }
        }
        if (into.getChildCount() == 0) into.addView(text(c, "Página vazia.", 15, Skin.Role.DIM));
    }

    private static TextView add(Context c, LinearLayout into, CharSequence s, int size, int left, int top, boolean bold) {
        TextView t = body(c, s, size);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(c, left), dp(c, top), 0, 0);
        into.addView(t);
        return t;
    }

    private static TextView body(Context c, CharSequence s, int size) {
        TextView t = text(c, s, size, Skin.Role.TEXT);
        t.setLineSpacing(dp(c, 3), 1);
        if (s instanceof Spanned && ((Spanned) s).getSpans(0, s.length(), ClickableSpan.class).length > 0)
            t.setMovementMethod(LinkMovementMethod.getInstance());
        return t;
    }

    private static CharSequence marked(Context c, String s, Go go) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        Matcher m = MARK.matcher(s);
        int at = 0;
        while (m.find()) {
            b.append(s, at, m.start());
            at = m.end();
            int from = b.length();
            Object look;
            if (m.group(2) != null) {
                String to = m.group(2).replaceAll("#.*", "").replaceAll(".*/", "");
                b.append(first(m.group(3), m.group(2)));
                look = new ClickableSpan() {
                    @Override public void onClick(View v) { go.to(to); }
                    @Override public void updateDrawState(TextPaint p) { p.setColor(link()); }
                };
            } else if (m.group(7) != null) { b.append(m.group(7)); look = new ForegroundColorSpan(Skin.now.dim); }
            else {
                b.append(first(m.group(1), m.group(4), m.group(6), m.group(8)));
                look = m.group(1) != null ? new StyleSpan(Typeface.BOLD) : m.group(8) != null ? new StyleSpan(Typeface.ITALIC)
                        : new ForegroundColorSpan(link());
            }
            b.setSpan(look, from, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return b.append(s, at, s.length());
    }

    /** The accent halfway to the text: alone it is too dark to read on the panel. */
    private static int link() {
        int a = Skin.now.accent, t = Skin.now.text, out = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) out = out << 8 | ((a >> shift & 255) + (t >> shift & 255)) / 2;
        return out;
    }

    // ── the day's use ───────────────────────────────────────────────────────

    /** u is Usage.forOwner or forGuest. */
    static void usage(Activity a, JSONObject u) {
        Page p = new Page(a, "Uso de hoje", "Fechar");
        p.body.addView(new Ring(a, u.optInt("pct"), u.optString("title")), new LinearLayout.LayoutParams(-1, dp(a, 230)));
        JSONArray rows = u.optJSONArray("rows");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            LinearLayout card = Skin.as(column(a), Skin.Role.PANEL);
            card.setPadding(dp(a, 16), dp(a, 12), dp(a, 16), dp(a, 14));
            LinearLayout top = new LinearLayout(a);
            top.addView(text(a, r.optString("name"), 16, Skin.Role.TEXT), new LinearLayout.LayoutParams(0, -2, 1));
            TextView n = text(a, r.optInt("pct") + "%", 16, Skin.Role.TEXT);
            n.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(n);
            card.addView(top);
            LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, dp(a, 6));
            bar.topMargin = dp(a, 8);
            card.addView(new Bar(a, r.optInt("pct")), bar);
            if (!r.optString("note").isEmpty()) {
                TextView s = text(a, r.optString("note"), 13, Skin.Role.DIM);
                s.setPadding(0, dp(a, 6), 0, 0);
                card.addView(s);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(a, 8);
            p.body.addView(card, lp);
        }
        TextView foot = text(a, u.optString("foot"), 13, Skin.Role.DIM);
        foot.setLineSpacing(dp(a, 2), 1);
        foot.setPadding(dp(a, 4), dp(a, 8), dp(a, 4), 0);
        p.body.addView(foot);
        p.show();
    }

    private static int fill(int pct) { return pct >= 90 ? 0xFFFF4D4D : pct >= 70 ? 0xFFFFB547 : Skin.now.accent; }

    private static final class Ring extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int pct;
        private final String under;

        Ring(Context c, int pct, String under) { super(c); this.pct = pct; this.under = under; setContentDescription(pct + "% " + under); }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) * 0.86f;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(r * 0.13f);
            p.setColor(Skin.now.panel);
            c.drawCircle(x, y, r, p);
            p.setColor(fill(pct));
            if (pct > 0) c.drawArc(x - r, y - r, x + r, y + r, -90, 3.6f * pct, false, p);
            p.setStyle(Paint.Style.FILL);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setColor(Skin.now.text);
            p.setTextSize(r * 0.5f);
            c.drawText(pct + "%", x, y + r * 0.1f, p);
            p.setTypeface(Typeface.DEFAULT);
            p.setColor(Skin.now.dim);
            p.setTextSize(r * 0.145f);
            c.drawText(under, x, y + r * 0.36f, p);
        }
    }

    private static final class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int pct;

        Bar(Context c, int pct) { super(c); this.pct = pct; }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(Skin.now.accent & 0x00FFFFFF | 0x33000000);
            c.drawRoundRect(0, 0, w, h, h / 2, h / 2, p);
            p.setColor(fill(pct));
            if (pct > 0) c.drawRoundRect(0, 0, Math.max(h, w * pct / 100), h, h / 2, h / 2, p);
        }
    }

    // ── the hours of night mode ─────────────────────────────────────────────

    interface Hours { void set(int from, int to); }

    static void hours(Activity a, int from, int to, Hours done) {
        int[] h = {from < 0 ? 0 : from, from < 0 ? 8 * 60 : to};
        LinearLayout both = new LinearLayout(a);
        both.setPadding(dp(a, 20), dp(a, 14), dp(a, 20), 0);
        for (int i = 0; i < 2; i++) {
            int which = i;
            LinearLayout col = column(a);
            TextView t = text(a, i == 0 ? "Liga às" : "Desliga às", 14, Skin.Role.DIM);
            t.setGravity(Gravity.CENTER);
            col.addView(t);
            Button b = button(a, clock(h[i]));
            b.setTextSize(26);
            b.setOnClickListener(v -> new TimePickerDialog(a, android.R.style.Theme_DeviceDefault_Dialog_Alert, (p, hour, min) -> {
                h[which] = hour * 60 + min;
                b.setText(clock(h[which]));
            }, h[which] / 60, h[which] % 60, true).show());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(a, 64));
            p.setMargins(dp(a, 6), dp(a, 6), dp(a, 6), 0);
            col.addView(b, p);
            both.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        }
        AlertDialog.Builder d = new AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Modo noturno automático")
                .setMessage(from < 0 ? "Escolha quando ele liga e desliga sozinho, todos os dias."
                        : "Programado das " + clock(from) + " às " + clock(to) + ", todos os dias.")
                .setView(both).setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", (x, w) -> { if (h[0] != h[1]) done.set(h[0], h[1]); });
        if (from >= 0) d.setNeutralButton("Tirar horário", (x, w) -> done.set(-1, -1));
        d.show();
    }

    private static String clock(int m) { return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60); }

    // ── small pieces ────────────────────────────────────────────────────────

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static TextView text(Context c, CharSequence s, int size, Skin.Role role) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(size);
        return Skin.as(t, role);
    }

    private static Button button(Context c, String s) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setPadding(0, 0, 0, 0);
        return Skin.as(b, Skin.Role.BUTTON);
    }
}
