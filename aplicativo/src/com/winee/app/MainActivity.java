package com.winee.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

/** The Winee anyone can install: she introduces herself, makes a profile and talks. The brain does the thinking. */
public class MainActivity extends Activity implements Hub.Screen, Updates.Screen {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private Orb orb;
    private TextView status, who, log, passwordText;
    private Button mic, left, right, notes, receive, alarms;
    private LinearLayout password, root, side;
    private FrameLayout head;
    private Button passwordDone;
    private AlertDialog welcome;
    private ModeButton night, fury, hours, gauge;
    private int from = -1, to = -1;
    private EditText passwordField;
    private ScrollView scroll;
    private Hub hub;
    private Voice voice;
    private Updates updates;
    private Hub.Status link = Hub.Status.SEARCHING;
    private String profile = "", naming = "", calling = "", owner = "o administrador";
    private boolean known, muted, asked, asking, answered;                  // known: the brain said who is logged in

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("winee", MODE_PRIVATE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new LinearLayout(this) {
            /** With the keyboard open, what is being typed matters more. Before measuring: a field left without height loses the focus. */
            @Override protected void onMeasure(int w, int h) {
                int wanted = MeasureSpec.getSize(h) < dp(560) ? GONE : VISIBLE;
                if (head != null && head.getVisibility() != wanted) head.setVisibility(wanted);
                super.onMeasure(w, h);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        Skin.as(root, Skin.Role.BACK);
        root.setPadding(dp(18), dp(14), dp(18), dp(14));
        root.addView(centre(label("W I N E E", 22, Skin.Role.TEXT)));
        root.addView(centre(label("Versão " + version(), 12, Skin.Role.DIM)));
        orb = new Orb(this);
        head = new FrameLayout(this);
        head.addView(orb);
        LinearLayout small = new LinearLayout(this);
        side = new LinearLayout(this);
        small.setOrientation(LinearLayout.VERTICAL);
        side.setOrientation(LinearLayout.VERTICAL);
        night = mode(side, ModeButton.MOON, () -> hub.send("mode", "which", "night"));
        fury = mode(side, ModeButton.FACE, () -> hub.send("mode", "which", "fury"));
        gauge = mode(small, ModeButton.GAUGE, () -> hub.send("usage"));
        hours = mode(small, ModeButton.CLOCK, () -> Panels.hours(this, from, to, (a, z) -> {
            if (hub != null) hub.send("hours", "from", "" + a, "to", "" + z);
        }));
        head.addView(side, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        head.addView(small, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        root.addView(head, new LinearLayout.LayoutParams(-1, dp(190)));
        root.addView(centre(status = label("", 18, Skin.Role.TEXT)));
        root.addView(centre(who = label("", 13, Skin.Role.DIM)));
        who.setPadding(0, dp(4), 0, dp(10));

        LinearLayout row = row(root);
        mic = button(row, "", v -> { if (voice == null) allow(); else muted = !muted; refresh(); });
        button(row, "Parar", v -> { if (voice != null) voice.hush(); if (hub != null) hub.send("stop"); Ring.hush(this); });
        row = row(root);
        notes = button(row, "Minhas Memórias", v -> { if (hub != null) hub.send("notes"); });
        alarms = button(row, "Alarmes e timers", v -> alarms());
        receive = button(row, "Atualizar ou passar a Winee", v -> bluetooth());
        row = row(root);
        left = button(row, "", v -> left());
        right = button(row, "", v -> right());

        password = new LinearLayout(this);
        password.setOrientation(LinearLayout.VERTICAL);
        password.addView(passwordText = label("", 14, Skin.Role.TEXT));
        LinearLayout typed = row(password);
        passwordField = field("Senha (4 ou mais letras ou números)");
        passwordField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        typed.addView(passwordField, new LinearLayout.LayoutParams(0, dp(50), 2));
        passwordDone = button(typed, "Criar", v -> {
            if (hub != null) { if (calling.isEmpty()) hub.send("call", "call", passwordField.getText().toString());
                else hub.send("password", "password", passwordField.getText().toString()); }
            passwordField.setText("");
        });
        passwordField.setImeOptions(EditorInfo.IME_ACTION_DONE);
        passwordField.setOnEditorActionListener((v, a, e) -> { passwordDone.performClick(); return true; });
        password.setPadding(dp(4), dp(8), dp(4), 0);
        root.addView(password);

        scroll = new ScrollView(this);
        log = label("", 14, Skin.Role.DIM);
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
            if (UNINSTALL.matcher(t).matches()) {              // understood here too: it must work without the brain
                line("Você: " + t);
                say.setText("");
                uninstall();
            } else if (SWITCH.matcher(t).matches()) {
                line("Você: " + t);
                say.setText("");
                mute(Ring.fold(t).contains("desativ"), false);
            } else if (!t.isEmpty() && hub != null && link == Hub.Status.CONNECTED) {
                line("Você: " + t);
                if (voice != null) voice.live = true;
                hub.send("text", "text", t);
                say.setText("");
            }
            return true;
        });
        root.addView(say, new LinearLayout.LayoutParams(-1, dp(48)));
        setContentView(root);
        Skin.now.wear(this, root);
        refresh();
    }

    // ── only while it is on the screen ──────────────────────────────────────

    @Override protected void onStart() {
        super.onStart();
        // Who already used it before this question existed is not asked again.
        if (prefs.getBoolean("accepted", false) || prefs.contains("central")) begin(); else welcome();
    }

    /** The very first time, before anything is asked of the phone or sent anywhere. */
    private void welcome() {
        if (welcome != null && welcome.isShowing()) return;
        welcome = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Instalação da Winee")
                .setMessage("A Winee é uma assistente de voz. Ela usa o microfone e só funciona no mesmo Wi-Fi da central, a Winee Cérebro.\n\n"
                        + "Deseja prosseguir com a instalação? Em seguida, o Android pede as permissões: microfone, para ouvir você; notificações, para os alarmes "
                        + "tocarem; e dispositivos por perto, para passar a Winee por Bluetooth.\n\nSe não quiser, o Android pede a sua confirmação e remove o aplicativo. O arquivo "
                        + "Winee-Celular.apk continua onde foi recebido, e você pode apagá-lo.")
                .setCancelable(false).setPositiveButton("Sim", (d, w) -> {
                    prefs.edit().putBoolean("accepted", true).apply();
                    begin();
                }).setNegativeButton("Não", (d, w) -> { uninstall(); finish(); }).show();
    }

    private void begin() {
        news();
        known = false;
        link = Hub.Status.SEARCHING;
        if (allowed()) voice();
        java.util.List<String> want = missing();
        if (!asked && !want.isEmpty() && (!allowed() || !prefs.getBoolean("asked_all", false))) {
            asked = asking = true;
            prefs.edit().putBoolean("asked_all", true).apply();
            requestPermissions(want.toArray(new String[0]), 1);
        }
        hub = new Hub(prefs, version(), this);
        Updates.Result.screen = this;
        Ring.screen = this::line;
        Reminders.arm(this);
        if (Updates.allowed(this)) updates = new Updates(this, this);
        tick();
    }

    @Override protected void onStop() {
        ui.removeCallbacksAndMessages(null);
        Ring.screen = null;
        if (welcome != null) welcome.dismiss();
        if (hub != null) hub.close();
        if (voice != null) voice.close();
        if (updates != null) updates.close();
        hub = null;
        voice = null;
        updates = null;
        super.onStop();
    }

    // ── updating and leaving ────────────────────────────────────────────────

    private static final java.util.regex.Pattern UNINSTALL = java.util.regex.Pattern.compile("(?iu)\\s*(winee[, ]+)?((eu )?quero |pode |por favor,? )*"
            + "(se )?desinstal(ar|e|a)([- ]se)?( (a |o |esse |este )?(winee|aplicativo|app))?( (deste|desse|do meu|do) celular)?[ .!]*");

    private static final java.util.regex.Pattern SWITCH = java.util.regex.Pattern.compile("(?iu)\\s*winee[, ]+(des)?ativ(e|ar|a)[ .!]*");

    /** By voice, by text or by her: the same as the button. */
    private void mute(boolean off, boolean beep) {
        if (voice == null) { line("O microfone ainda não foi permitido neste celular."); return; }
        muted = off;
        if (off) voice.hush();
        if (beep) voice.beep(!off);
        refresh();
    }

    private void alarms() {
        java.util.List<JSONObject> all = Reminders.of(this, profile);
        AlertDialog.Builder b = dialog("Alarmes e timers", all.isEmpty() ? "Nada marcado. Peça por voz ou escreva: “me acorda às 7”, “timer de 10 minutos”, "
                + "“me lembra de beber água às 15h”." : null).setNegativeButton("Fechar", null);
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = Reminders.when(all.get(i).optLong("at")) + "  " + Reminders.name(all.get(i))
                + (all.get(i).optString("repeat").isEmpty() ? "" : " (" + all.get(i).optString("repeat").replace("diario", "todo dia").replace("dias_uteis", "dias úteis").replace("semanal", "toda semana") + ")");
        if (names.length > 0) b.setItems(names, (d, i) -> dialog("Apagar?", names[i]).setPositiveButton("Apagar", (x, w) -> {
            try { Reminders.run(this, new JSONObject().put("action", "apagar").put("id", all.get(i).optString("id")).put("who", profile)); }
            catch (org.json.JSONException e) { line("Não apaguei: " + e.getMessage()); }
            alarms();
        }).show());
        b.show();
    }

    /** She was asked for an alarm: it is set in this phone, and the brain gets the answer to tell. */
    private void remind(int id, JSONObject a) {
        String r;
        try { r = Reminders.run(this, a.put("who", profile)); } catch (Exception e) { r = "failed: " + e.getMessage(); }
        if (r.startsWith("ok") && a.optString("action", "criar").equals("criar") && !Ring.allowed(this)) {
            r += ". Mas só toca se a pessoa permitir as notificações da Winee: a pergunta está na tela agora. Peça que ela permita";
            if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
        }
        if (hub != null) hub.send("reminded", "id", "" + id, "r", r);
    }

    /** Android asks, and only then removes it. */
    private void uninstall() {
        line("Abrindo a desinstalação. O Android vai pedir a sua confirmação.");
        try { startActivity(new android.content.Intent(android.content.Intent.ACTION_DELETE, android.net.Uri.parse("package:" + getPackageName()))); }
        catch (android.content.ActivityNotFoundException e) { line("Não consegui abrir. Segure o ícone da Winee e toque em Desinstalar."); }
    }

    private Runnable after;                                         // what was wanted when Bluetooth had to be allowed first

    private void near(Runnable then) {
        if (Updates.allowed(this)) { then.run(); return; }
        after = then;
        requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 2);
    }

    private void bluetooth() {
        dialog("Atualizar ou passar a Winee", null).setItems(new String[]{"Procurar atualização pelo Wi-Fi", "Instalar em outro celular", "Passar só a atualização", "Receber por Bluetooth"}, (d, i) -> {
            if (i > 0) near(i == 3 ? this::receive : () -> share(i == 2));
            else if (link != Hub.Status.CONNECTED || hub == null) line("Para procurar atualização, conecte este celular ao Wi-Fi da Winee Cérebro.");
            else hub.send("update");
        }).show();
    }

    /** This same app, as it is installed here. The other person accepts it there, and Android asks them too. */
    private void share(boolean update) {
        Pass.ask(this, update, (to, u) -> {
            try {
                android.content.pm.PackageInfo me = getPackageManager().getPackageInfo(getPackageName(), 0);
                String name = Pass.name(to);
                boolean going = Pass.send(to, u, new java.io.File(getApplicationInfo().sourceDir), Updates.code(me), me.versionName, "Outra pessoa com a Winee",
                        told -> line("Bluetooth, " + name + ": " + told + "."));
                line(going ? "Enviando para " + name + ". A pessoa precisa aceitar na tela dela." : "Ainda estou enviando para outro celular.");
            } catch (PackageManager.NameNotFoundException e) { line("Não consegui enviar."); }
        });
    }

    /** What the brain has, after the button. */
    private void offer(String version, String notes) {
        if (version.isEmpty()) { line("Você já tem a versão mais nova, a " + version() + "."); return; }
        dialog("Atualização " + version, "Este celular tem a versão " + version() + ".\n\nO que muda:\n" + notes).setNegativeButton("Agora não", null)
                .setPositiveButton("Atualizar", (d, w) -> { if (hub != null) hub.send("update", "get", "1"); line("Baixando a atualização..."); }).show();
    }

    /** The new version came: checked like one that comes by Bluetooth, and installed once she has finished talking. */
    private void take(JSONObject m) {
        Hub h = hub;
        new Thread(() -> {
            String r;
            java.io.File f = new java.io.File(getCacheDir(), "wifi.apk");
            try {
                try (java.io.OutputStream out = new java.io.FileOutputStream(f)) { out.write(Base64.decode(m.optString("d"), 0)); }
                r = Updates.ours(this, f) ? "ok: a versão " + m.optString("version") + " chegou a este celular e será instalada em segundos. Diga em uma frase que o aplicativo vai fechar, "
                        + "que o Android pode pedir para confirmar, e que ao abrir de novo a tela mostra o que mudou" : "failed: o arquivo não é uma versão mais nova e verdadeira da Winee";
            } catch (Exception e) { r = "failed: não consegui guardar o arquivo"; }
            if (h != null) h.send("reminded", "id", m.optString("id"), "r", r);
            if (!r.startsWith("ok")) { f.delete(); line("Não atualizei: " + r.substring(8) + "."); return; }
            try {
                Voice v = voice;
                long start = System.currentTimeMillis(), quiet = start;
                while (v != null && v.live && System.currentTimeMillis() - start < 15_000 && System.currentTimeMillis() - quiet < 4000) {
                    if (v.speaking()) quiet = System.currentTimeMillis() - 2500;
                    Thread.sleep(200);
                }
                if (!getPackageManager().canRequestPackageInstalls()) line("Na primeira vez, o Android pede para permitir que a Winee instale atualizações: toque em "
                        + "Configurações, ligue a permissão, volte e toque em Instalar.");
                Updates.install(this, f);
            } catch (Exception e) { line("Não consegui instalar a atualização."); }
        }, "Update").start();
    }

    /** The first time a new version is opened. Nobody who just installed it is told what changed. */
    private void news() {
        String now = version(), seen = prefs.getString("seen", "");
        if (seen.equals(now)) return;
        prefs.edit().putString("seen", now).apply();
        if (seen.isEmpty() && !prefs.contains("central")) return;
        String t = "";
        try (java.io.InputStream in = getResources().openRawResource(R.raw.novidades)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] k = new byte[4096];
            for (int n; (n = in.read(k)) > 0; ) b.write(k, 0, n);
            t = News.between(b.toString("UTF-8"), seen, now);
        } catch (java.io.IOException ignored) { }
        if (!t.isEmpty()) new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Winee atualizada: versão " + now)
                .setMessage("O que mudou:\n" + t).setPositiveButton("Entendi", null).show();
    }

    private void receive() {
        android.bluetooth.BluetoothManager m = getSystemService(android.bluetooth.BluetoothManager.class);
        boolean on = m != null && m.getAdapter() != null && m.getAdapter().isEnabled();
        line(on ? "Pronta para receber. Deixe esta tela aberta, perto do outro celular, e peça a " + owner + ", ou a outra pessoa com a versão nova, para passar a atualização. Os dois celulares "
                + "precisam estar pareados no Bluetooth." : "Ligue o Bluetooth deste celular para receber a atualização.");
    }

    @Override public boolean accepts(String question) throws InterruptedException {
        java.util.concurrent.SynchronousQueue<Boolean> said = new java.util.concurrent.SynchronousQueue<>();
        AlertDialog[] d = new AlertDialog[1];
        ui.post(() -> {
            if (updates == null || isFinishing()) return;
            d[0] = dialog("Atualizar a Winee?", question).setNegativeButton("Agora não", (x, w) -> said.offer(false))
                    .setPositiveButton("Atualizar", (x, w) -> said.offer(true)).setOnCancelListener(x -> said.offer(false)).show();
        });
        Boolean yes = said.poll(90, java.util.concurrent.TimeUnit.SECONDS);
        if (yes == null) ui.post(() -> { if (d[0] != null && d[0].isShowing()) d[0].dismiss(); });
        return yes != null && yes;
    }

    /** All at once, before the profile: Android shows them one after the other. */
    private java.util.List<String> missing() {
        java.util.List<String> all = new java.util.ArrayList<>();
        all.add(Manifest.permission.RECORD_AUDIO);
        if (android.os.Build.VERSION.SDK_INT >= 33) all.add(Manifest.permission.POST_NOTIFICATIONS);
        if (android.os.Build.VERSION.SDK_INT >= 31) all.add(Manifest.permission.BLUETOOTH_CONNECT);
        all.removeIf(p -> checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED);
        return all;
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
        voice = new Voice(s -> { Hub h = hub; if (h != null) h.audio(s); }, s -> { Hub h = hub; if (h != null) h.command(s); },
                (m, played) -> { Hub h = hub; if (h != null) h.over(m, played); }, e -> ui.post(() -> line("Microfone: " + e)));
        refresh();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == 2) {
            if (!Updates.allowed(this)) line("Sem essa permissão eu não passo nem recebo a Winee por Bluetooth. Para mudar: Configurações, Aplicativos, Winee, Permissões.");
            else {
                if (updates == null && hub != null) updates = new Updates(this, this);
                Runnable next = after;
                after = null;
                if (next != null) next.run();
            }
            return;
        }
        if (code == 3) {
            line(Ring.allowed(this) ? "Notificações permitidas: os alarmes vão tocar." : "Sem as notificações, os alarmes não tocam. Para mudar: Configurações, Aplicativos, Winee, Notificações.");
            return;
        }
        answered = true;
        asking = false;
        java.util.List<String> no = missing(), now = java.util.Arrays.asList(p);
        if (now.contains(Manifest.permission.POST_NOTIFICATIONS) && no.contains(Manifest.permission.POST_NOTIFICATIONS))
            line("Sem as notificações, os alarmes e lembretes não tocam. Para mudar: Configurações, Aplicativos, Winee, Notificações.");
        if (now.contains(Manifest.permission.BLUETOOTH_CONNECT)) {
            if (no.contains(Manifest.permission.BLUETOOTH_CONNECT)) line("Sem o Bluetooth, dá para usar e atualizar a Winee pelo Wi-Fi, mas não passar para outro celular.");
            else if (updates == null && hub != null) updates = new Updates(this, this);
        }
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
            case "hush": if (v != null) v.hush(); ui.post(this::refresh); return;
            case "live": if (v != null) v.live = m.optBoolean("on"); return;
            default: break;
        }
        ui.post(() -> {
            if (hub == null) return;
            switch (m.optString("t")) {
                case "state":
                    profile = m.optString("profile");
                    if (!naming.equals(m.optString("naming")) || !calling.equals(m.optString("calling"))) passwordField.setText("");
                    naming = m.optString("naming");
                    calling = m.optString("calling");
                    passwordField.setHint(calling.isEmpty() ? "Nome ou apelido" : "Senha (4 ou mais letras ou números)");
                    passwordField.setInputType(InputType.TYPE_CLASS_TEXT | (calling.isEmpty() ? InputType.TYPE_TEXT_FLAG_CAP_WORDS : InputType.TYPE_TEXT_VARIATION_PASSWORD));
                    owner = m.optString("owner", owner);
                    from = m.optInt("from", -1);
                    to = m.optInt("to", -1);
                    night.show(m.optBoolean("night"));
                    fury.show(m.optBoolean("fury"));
                    hours.show(from >= 0);
                    gauge.percent(m.optInt("pct", -1));
                    Skin skin = Skin.of(m.optBoolean("night"), m.optBoolean("fury"));
                    if (skin != Skin.now) skin.wear(this, root);
                    known = true;
                    introduce();
                    break;
                case "said":
                    if (!m.optString("you").isEmpty()) line("Você: " + m.optString("you"));
                    if (!m.optString("winee").isEmpty()) line("Winee: " + m.optString("winee"));
                    break;
                case "usage": Panels.usage(this, m.optJSONObject("usage")); break;
                case "notes": notes(m.optJSONArray("pages")); break;
                case "uninstall": uninstall(); break;
                case "update": offer(m.optString("version"), m.optString("notes")); break;
                case "apk": take(m); break;
                case "share": near(() -> share(m.optBoolean("update"))); break;
                case "mic": mute(!m.optBoolean("on"), true); break;
                case "remind": remind(m.optInt("id"), m.optJSONObject("args")); break;
                case "note": line("Aviso: " + m.optString("text") + "."); break;
                default: break;
            }
            refresh();
        });
    }

    private void notes(org.json.JSONArray all) {
        java.util.Map<String, String> pages = new java.util.LinkedHashMap<>();
        for (int i = 0; all != null && i < all.length(); i++) pages.put(all.optJSONObject(i).optString("path"), all.optJSONObject(i).optString("text"));
        Panels.notes(this, new Panels.Notes() {
            @Override public java.util.List<String> pages() { return new java.util.ArrayList<>(pages.keySet()); }
            @Override public String read(String path) { return pages.get(path); }
            @Override public Runnable create() { return null; }
            @Override public Runnable edit(String path) { return null; }
        });
    }

    /** Once the microphone was answered for: her voice would otherwise talk over Android's question. */
    private void introduce() {
        if (known && !asking && profile.isEmpty() && hub != null && (allowed() || answered)) hub.send("begin");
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
            EditText name = field("Nome do perfil"), call = field("Como a Winee deve chamar você");
            name.setSingleLine();
            call.setSingleLine();
            LinearLayout both = new LinearLayout(this);
            both.setOrientation(LinearLayout.VERTICAL);
            both.addView(name);
            both.addView(call);
            dialog("Criar perfil", "Suas memórias ficam guardadas na central, separadas das dos outros perfis. " + owner
                    + ", o administrador, também pode ler. O que você fala é processado pelo Google Gemini. A senha vem em seguida.").setView(both)
                    .setPositiveButton("Aceito, continuar", (d, w) -> { if (hub != null) hub.send("name", "name", name.getText().toString(), "call", call.getText().toString()); }).show();
        } else enter("Trocar de perfil");
    }

    private void right() {
        if (!known) { if (link != Hub.Status.CHANGED) address(); }
        else if (profile.isEmpty()) enter("Entrar no perfil");
        else dialog("Deseja mesmo sair?", "Você sai do perfil " + profile + ". Para entrar de novo, aqui ou em outro celular, será preciso a senha.")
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
        if (v != null) { v.on = ready && !muted; v.waiting = ready && muted; }
        boolean open = v != null && v.live;
        status.setText(link == Hub.Status.CHANGED ? "A central mudou" : link == Hub.Status.NOT_FOUND ? "Não achei a Winee Cérebro"
                : !ready ? "Procurando a Winee Cérebro..." : speaking ? "Falando" : v == null ? "Sem microfone" : muted ? "Microfone desligado. Diga “Winee Ative”" : "Ouvindo");
        who.setText(link == Hub.Status.NOT_FOUND ? "Conecte este celular ao mesmo Wi-Fi dela." : !ready ? ""
                : profile.isEmpty() ? "Nenhum perfil em uso" : "Perfil: " + profile);
        side.setVisibility(ready && !profile.isEmpty() ? View.VISIBLE : View.GONE);
        hours.setVisibility(side.getVisibility());
        gauge.setVisibility(ready ? View.VISIBLE : View.GONE);
        notes.setVisibility(side.getVisibility());
        alarms.setVisibility(side.getVisibility());
        orb.show(!ready || muted || v == null ? Skin.now.off : speaking ? Skin.now.accent : Skin.now.ears, ready && (speaking || open && !muted), speaking);
        mic.setText(v == null ? "Permitir microfone" : muted ? "Ligar microfone" : "Desligar microfone");
        left.setText(link == Hub.Status.CHANGED ? "Resolver" : !ready ? "Endereço da central" : !naming.isEmpty() ? "Cancelar"
                : profile.isEmpty() ? "Criar perfil" : "Trocar de perfil");
        right.setText(profile.isEmpty() ? "Já tenho perfil" : "Sair");
        right.setVisibility(ready && naming.isEmpty() ? View.VISIBLE : View.GONE);
        password.setVisibility(ready && !naming.isEmpty() ? View.VISIBLE : View.GONE);
        passwordText.setText(calling.isEmpty() ? "Como a Winee deve chamar você? Fale ou digite aqui." : "Senha do perfil " + naming + ": fale ou digite aqui.");
        passwordDone.setText(calling.isEmpty() ? "Continuar" : "Criar");
    }

    @Override public void line(String s) {
        if (Looper.myLooper() != Looper.getMainLooper()) { ui.post(() -> line(s)); return; }
        String t = log.getText() + (log.length() > 0 ? "\n\n" : "") + s;
        log.setText(t.length() > 8000 ? t.substring(t.length() - 8000) : t);
        scroll.post(() -> scroll.scrollTo(0, log.getHeight()));      // fullScroll would take the focus from what is being typed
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

    private ModeButton mode(LinearLayout column, int kind, Runnable press) {
        ModeButton m = new ModeButton(this, kind);
        m.setOnClickListener(v -> { if (hub != null) press.run(); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(46), dp(46));
        p.setMargins(0, dp(5), 0, dp(5));
        column.addView(m, p);
        return m;
    }

    private TextView label(String s, int size, Skin.Role role) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        return Skin.as(t, role);
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        Skin.as(e, Skin.Role.TEXT);
        e.setTextSize(16);
        e.setPadding(dp(14), dp(8), dp(14), dp(8));
        return e;
    }

    private LinearLayout row(LinearLayout root) {
        LinearLayout r = new LinearLayout(this);
        r.setBaselineAligned(false);              // a label of two lines would push its button down
        root.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }

    private Button button(LinearLayout row, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setPadding(dp(4), 0, dp(4), 0);       // two lines fit
        b.setStateListAnimator(null);
        Skin.as(b, Skin.Role.BUTTON);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(50), 1);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(b, p);
        return b;
    }
}
