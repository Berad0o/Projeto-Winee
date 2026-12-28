package com.winee.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/** The Winee anyone can install: she introduces herself, makes a profile and talks. The brain does the thinking. */
public class MainActivity extends Activity implements Hub.Screen {
    private static final int BG = 0xFF06040F, ACCENT = 0xFF6A3DFF, TEXT = 0xFFE4DEFF, DIM = 0xFF9A8FD0;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Orb orb;
    private TextView status, who, log, passwordText;
    private Button mic, left, right;
    private LinearLayout password;
    private EditText passwordField;
    private ScrollView scroll;
    private Hub hub;
    private Voice voice;
    private Hub.Status link = Hub.Status.SEARCHING;
    private String profile = "", naming = "", owner = "o administrador";
    private boolean known, muted, asked, answered;                  // known: the brain said who is logged in

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("winee", MODE_PRIVATE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(18), dp(14), dp(18), dp(14));
        root.addView(centre(label("W I N E E", 22, TEXT)));
        root.addView(centre(label("Versão " + version(), 12, DIM)));
        orb = new Orb(this);
        root.addView(orb, new LinearLayout.LayoutParams(-1, dp(190)));
        root.addView(centre(status = label("", 18, TEXT)));
        root.addView(centre(who = label("", 13, DIM)));
        who.setPadding(0, dp(4), 0, dp(10));

        LinearLayout row = row(root);
        mic = button(row, "", v -> { if (voice == null) allow(); else muted = !muted; refresh(); });
        button(row, "Parar", v -> { if (voice != null) voice.hush(); if (hub != null) hub.send("stop"); });
        row = row(root);
        left = button(row, "", v -> left());
        right = button(row, "", v -> right());

        password = new LinearLayout(this);
        password.setOrientation(LinearLayout.VERTICAL);
        password.addView(passwordText = label("", 14, TEXT));
        LinearLayout typed = row(password);
        passwordField = field("Senha (4 ou mais letras ou números)");
        passwordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        typed.addView(passwordField, new LinearLayout.LayoutParams(0, dp(50), 2));
        button(typed, "Criar", v -> {
            if (hub != null) hub.send("password", "password", passwordField.getText().toString());
            passwordField.setText("");
        });
        password.setPadding(dp(4), dp(8), dp(4), 0);
        root.addView(password);

        scroll = new ScrollView(this);
        log = label("", 14, DIM);
        log.setTextIsSelectable(true);
        scroll.addView(log);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
        lp.topMargin = dp(12);
        root.addView(scroll, lp);
        EditText say = field("Digite uma mensagem");
        say.setSingleLine();
        say.setImeOptions(EditorInfo.IME_ACTION_SEND);
        say.setOnEditorActionListener((v, a, e) -> {
            String t = say.getText().toString().trim();
            if (!t.isEmpty() && hub != null && link == Hub.Status.CONNECTED) {
                line("Você: " + t);
                if (voice != null) voice.live = true;
                hub.send("text", "text", t);
                say.setText("");
            }
            return true;
        });
        root.addView(say, new LinearLayout.LayoutParams(-1, dp(48)));
        setContentView(root);
        refresh();
    }

    // ── only while it is on the screen ──────────────────────────────────────

    @Override protected void onStart() {
        super.onStart();
        known = false;
        link = Hub.Status.SEARCHING;
        if (allowed()) voice();
        else if (!asked) { asked = true; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1); }
        hub = new Hub(prefs, this);
        tick();
    }

    @Override protected void onStop() {
        ui.removeCallbacksAndMessages(null);
        if (hub != null) hub.close();
        if (voice != null) voice.close();
        hub = null;
        voice = null;
        super.onStop();
    }

    private boolean allowed() { return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    /** Android stops asking after two refusals: from then on only its settings can allow it. */
    private void allow() {
        if (allowed()) voice();
        else if (!prefs.getBoolean("refused", false) || shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        else startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())));
    }

    private void voice() {
        if (voice != null) return;
        voice = new Voice(s -> { Hub h = hub; if (h != null) h.audio(s); }, e -> ui.post(() -> line("Microfone: " + e)));
        refresh();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        answered = true;
        if (allowed()) { if (hub != null) voice(); }
        else {
            prefs.edit().putBoolean("refused", true).apply();
            line("Sem o microfone eu não ouço você, mas dá para digitar.");
        }
        introduce();
        refresh();
    }

    private void tick() {
        refresh();
        ui.postDelayed(this::tick, 300);
    }

    // ── from the brain ──────────────────────────────────────────────────────

    @Override public void status(Hub.Status s) {
        ui.post(() -> {
            if (hub == null) return;
            link = s;
            if (s != Hub.Status.CONNECTED) { known = false; if (voice != null) voice.live = false; }
            refresh();
        });
    }

    @Override public void message(JSONObject m) {
        Voice v = voice;
        switch (m.optString("t")) {
            case "audio": if (v != null) v.say(Base64.decode(m.optString("d"), 0)); return;
            case "hush": if (v != null) v.hush(); return;
            case "live": if (v != null) v.live = m.optBoolean("on"); return;
            default: break;
        }
        ui.post(() -> {
            if (hub == null) return;
            switch (m.optString("t")) {
                case "state":
                    profile = m.optString("profile");
                    naming = m.optString("naming");
                    owner = m.optString("owner", owner);
                    known = true;
                    introduce();
                    break;
                case "said":
                    if (!m.optString("you").isEmpty()) line("Você: " + m.optString("you"));
                    if (!m.optString("winee").isEmpty()) line("Winee: " + m.optString("winee"));
                    break;
                case "note": line("Aviso: " + m.optString("text") + "."); break;
                default: break;
            }
            refresh();
        });
    }

    /** Once the microphone was answered for: her voice would otherwise talk over Android's question. */
    private void introduce() {
        if (known && profile.isEmpty() && hub != null && (allowed() || answered)) hub.send("begin");
    }

    // ── the buttons ─────────────────────────────────────────────────────────

    private void left() {
        if (link == Hub.Status.CHANGED) {
            dialog("Central diferente", "Esta não é a mesma Winee Cérebro de antes. Confie nela só se quem cuida da central "
                    + "disser que ela foi trocada ou reinstalada. Será preciso entrar com a senha de novo.")
                    .setPositiveButton("Confiar", (d, w) -> prefs.edit().remove("central").remove("token").apply()).show();
        } else if (!known) address();
        else if (!naming.isEmpty()) hub.send("cancel");
        else if (profile.isEmpty()) {
            EditText name = field("Nome do perfil");
            dialog("Criar perfil", "Suas memórias ficam guardadas na central, separadas das dos outros perfis. " + owner
                    + ", o administrador, também pode ler. O que você fala é processado pelo Google Gemini.").setView(name)
                    .setPositiveButton("Aceito, continuar", (d, w) -> { if (hub != null) hub.send("name", "name", name.getText().toString()); }).show();
        } else enter("Trocar de perfil");
    }

    private void right() {
        if (!known) { if (link != Hub.Status.CHANGED) address(); }
        else if (profile.isEmpty()) enter("Entrar no perfil");
        else dialog("Sair do perfil " + profile + "?", "Para entrar de novo será preciso a senha.")
                    .setPositiveButton("Sair", (d, w) -> { if (hub != null) hub.send("logout"); log.setText(""); }).show();
    }

    private void enter(String title) {
        LinearLayout both = new LinearLayout(this);
        both.setOrientation(LinearLayout.VERTICAL);
        EditText name = field("Nome do perfil"), pass = field("Senha");
        name.setSingleLine();
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        both.addView(name);
        both.addView(pass);
        dialog(title, null).setView(both).setPositiveButton("Entrar", (d, w) -> {
            if (hub != null) hub.send("login", "name", name.getText().toString(), "password", pass.getText().toString());
        }).show();
    }

    private void address() {
        EditText t = field("192.168.0.10");
        t.setText(prefs.getString("address", ""));
        dialog("Endereço da central", "Ele aparece na Winee Cérebro, no botão Perfis. Só é preciso se eu não achar sozinha.").setView(t)
                .setPositiveButton("Salvar", (d, w) -> {
                    String a = t.getText().toString().trim();
                    if (a.isEmpty() || a.matches("\\d{1,3}(\\.\\d{1,3}){3}")) prefs.edit().putString("address", a).apply();
                    else line("Esse endereço não parece certo.");
                }).show();
    }

    // ── the screen ──────────────────────────────────────────────────────────

    private void refresh() {
        Voice v = voice;
        boolean ready = link == Hub.Status.CONNECTED && known, speaking = v != null && v.speaking();
        if (v != null) v.on = ready && !muted;
        boolean open = v != null && v.live;
        status.setText(link == Hub.Status.CHANGED ? "A central mudou" : link == Hub.Status.NOT_FOUND ? "Não achei a Winee Cérebro"
                : !ready ? "Procurando a Winee Cérebro..." : speaking ? "Falando" : v == null ? "Sem microfone" : muted ? "Microfone desligado" : "Ouvindo");
        who.setText(link == Hub.Status.NOT_FOUND ? "Conecte este celular ao mesmo Wi-Fi dela." : !ready ? ""
                : profile.isEmpty() ? "Nenhum perfil em uso" : "Perfil: " + profile);
        orb.show(!ready || muted || v == null ? Orb.OFF : speaking ? ACCENT : Orb.EARS, ready && (speaking || open && !muted), speaking);
        mic.setText(v == null ? "Permitir microfone" : muted ? "Ligar microfone" : "Desligar microfone");
        left.setText(link == Hub.Status.CHANGED ? "Resolver" : !ready ? "Endereço da central" : !naming.isEmpty() ? "Cancelar"
                : profile.isEmpty() ? "Criar perfil" : "Trocar de perfil");
        right.setText(profile.isEmpty() ? "Já tenho perfil" : "Sair do perfil");
        right.setVisibility(ready && naming.isEmpty() ? View.VISIBLE : View.GONE);
        password.setVisibility(ready && !naming.isEmpty() ? View.VISIBLE : View.GONE);
        passwordText.setText("Senha do perfil " + naming + ": fale ou digite aqui.");
    }

    private void line(String s) {
        String t = log.getText() + (log.length() > 0 ? "\n\n" : "") + s;
        log.setText(t.length() > 8000 ? t.substring(t.length() - 8000) : t);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private AlertDialog.Builder dialog(String title, String text) {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setMessage(text)
                .setNegativeButton("Cancelar", null);
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "?"; }
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private static TextView centre(TextView t) { t.setGravity(Gravity.CENTER); return t; }

    private TextView label(String s, int size, int colour) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(colour);
        return t;
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextColor(TEXT);
        e.setHintTextColor(DIM);
        e.setTextSize(16);
        e.setPadding(dp(14), dp(8), dp(14), dp(8));
        return e;
    }

    private LinearLayout row(LinearLayout root) {
        LinearLayout r = new LinearLayout(this);
        root.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private Button button(LinearLayout row, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF120B2E);
        g.setStroke(dp(1), ACCENT);
        g.setCornerRadius(dp(8));
        b.setBackground(g);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(50), 1);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(b, p);
        return b;
    }
}
