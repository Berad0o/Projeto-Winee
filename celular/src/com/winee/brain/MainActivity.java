package com.winee.brain;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.List;

/** The screen: what the brain is doing, the microphone, pairing and the notes. */
public class MainActivity extends Activity {
    private Orb orb;
    private TextView status, peers, log;
    private Button mic;
    private ModeButton night, fury, hours, gauge;
    private ScrollView scroll;
    private View content;
    private Rest rest;
    private long touched, restedAt;
    private boolean asked;
    private final android.os.Handler clock = new android.os.Handler(android.os.Looper.getMainLooper());

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Skin.as(root, Skin.Role.BACK);
        root.setPadding(dp(18), dp(14), dp(18), dp(14));

        TextView title = label("W I N E E", 22, Skin.Role.TEXT);
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView version = label("Versão Celular: " + version(), 12, Skin.Role.DIM);
        version.setGravity(Gravity.CENTER);
        root.addView(version);
        orb = new Orb(this);
        FrameLayout head = new FrameLayout(this);
        head.addView(orb);
        LinearLayout modes = new LinearLayout(this), small = new LinearLayout(this);
        modes.setOrientation(LinearLayout.VERTICAL);
        small.setOrientation(LinearLayout.VERTICAL);
        night = mode(modes, ModeButton.MOON, w -> w.pressMode(Modes.NIGHT));
        fury = mode(modes, ModeButton.FACE, w -> w.pressMode(Modes.FURY));
        gauge = mode(small, ModeButton.GAUGE, w -> Panels.usage(this, w.usage.forOwner(w.profiles)));
        hours = mode(small, ModeButton.CLOCK, w -> Panels.hours(this, w.modes.from(), w.modes.to(), (from, to) -> w.modes.auto(from, to)));
        head.addView(modes, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        head.addView(small, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
        root.addView(head, new LinearLayout.LayoutParams(-1, dp(210)));
        status = label("", 18, Skin.Role.TEXT);
        status.setGravity(Gravity.CENTER);
        root.addView(status);
        peers = label("", 13, Skin.Role.DIM);
        peers.setGravity(Gravity.CENTER);
        peers.setPadding(0, dp(4), 0, dp(12));
        root.addView(peers);

        LinearLayout row = row(root);
        mic = button(row, "", v -> { if (brain() != null) brain().pressMic(); else begin(); });
        button(row, "Parar", v -> { if (brain() != null) brain().stopTalking(); });
        row = row(root);
        button(row, "Parear", v -> showCode());
        button(row, "Minhas Memórias", v -> showPages());
        button(row, "Perfis", v -> showProfiles());

        scroll = new ScrollView(this);
        log = label("", 13, Skin.Role.DIM);
        log.setTextIsSelectable(true);
        scroll.addView(log);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
        lp.topMargin = dp(12);
        root.addView(scroll, lp);

        EditText say = field("Digite um pedido");
        say.setSingleLine();
        say.setImeOptions(EditorInfo.IME_ACTION_SEND);
        say.setOnEditorActionListener((v, a, e) -> {
            String t = say.getText().toString().trim();
            if (!t.isEmpty() && brain() != null) { brain().type(t); say.setText(""); }
            return true;
        });
        root.addView(say, new LinearLayout.LayoutParams(-1, dp(48)));
        content = root;
        rest = new Rest(this);
        rest.setVisibility(View.GONE);
        rest.setOnClickListener(v -> wake());
        FrameLayout frame = new FrameLayout(this);
        Skin.as(frame, Skin.Role.BACK);
        frame.addView(root);
        frame.addView(rest);
        setContentView(frame);
        Skin.now.wear(this, frame);
        opened(getIntent());
        begin();
    }

    @Override protected void onResume() {
        super.onResume();
        BrainService.onState = () -> runOnUiThread(this::refresh);
        Log.listener = () -> runOnUiThread(this::refresh);
        refresh();
        if (BrainService.current == null
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            startForegroundService(new Intent(this, BrainService.class));
        touched = System.currentTimeMillis();
        tick();
        askToOpenAlone();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        opened(i);
    }

    /** Opened by itself, maybe over the lock screen: then only the resting clock is shown. */
    private void opened(Intent i) {
        boolean auto = i != null && i.getBooleanExtra(Alive.AUTO, false);
        setShowWhenLocked(auto);
        setTurnScreenOn(auto);
        if (auto && getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) rest();
    }

    // ── the resting screen ──────────────────────────────────────────────────

    private static final long REST_AFTER = 2 * 60_000;

    @Override public void onUserInteraction() { touched = System.currentTimeMillis(); }

    /** Every minute, on the minute: the clock moves, and after a while without touch it takes the screen. */
    private void tick() {
        clock.removeCallbacksAndMessages(null);
        Intent battery = registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery != null && battery.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0)
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        long now = System.currentTimeMillis();
        if (rest.getVisibility() == View.VISIBLE) rest.move();
        else if (now - Math.max(touched, BrainService.active) >= REST_AFTER && hasWindowFocus()
                && (brain() == null || !brain().busy())) rest();
        clock.postDelayed(this::tick, 60_000 - now % 60_000 + 50);
    }

    private void rest() {
        restedAt = System.currentTimeMillis();
        content.setVisibility(View.INVISIBLE);             // nothing under it is drawn
        rest.setVisibility(View.VISIBLE);
        rest.move();
        look(true);
    }

    private void wake() {
        android.app.KeyguardManager k = getSystemService(android.app.KeyguardManager.class);
        if (k.isKeyguardLocked()) {
            k.requestDismissKeyguard(this, new android.app.KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { awake(); }
            });
        } else awake();
    }

    private void awake() {
        touched = System.currentTimeMillis();
        setShowWhenLocked(false);
        rest.setVisibility(View.GONE);
        content.setVisibility(View.VISIBLE);
        look(false);
        refresh();
    }

    private void look(boolean resting) {
        android.view.WindowManager.LayoutParams p = getWindow().getAttributes();
        p.screenBrightness = resting ? 0.02f : android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(p);
        getWindow().getDecorView().setSystemUiVisibility(resting ? View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY : 0);
    }

    private void askToOpenAlone() {
        if (asked || Settings.canDrawOverlays(this) || rest.getVisibility() == View.VISIBLE) return;
        asked = true;
        dialog().setTitle("Abrir sozinha").setMessage("Para eu voltar sozinha quando o celular reiniciar ou o "
                        + "aplicativo fechar, ligue a Winee em “Aparecer sobre outros apps”.")
                .setNegativeButton("Agora não", null)
                .setPositiveButton("Abrir ajuste", (d, w) -> startActivity(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())))).show();
    }

    @Override protected void onPause() {
        clock.removeCallbacksAndMessages(null);
        BrainService.onState = null;
        Log.listener = null;
        super.onPause();
    }

    private BrainService brain() { return BrainService.current; }

    private void begin() {
        String[] want = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO};
        if (checkSelfPermission(want[0]) != PackageManager.PERMISSION_GRANTED) requestPermissions(want, 1);
        else { startForegroundService(new Intent(this, BrainService.class)); keepAlive(); }
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == 2) {
            Log.add(r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED ? "Agenda liberada, só para leitura."
                    : "Agenda não liberada. Para mudar: Configurações, Aplicativos, Winee, Permissões.");
            return;
        }
        if (code == 3) {
            Log.add(r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED ? "Bluetooth liberado. Pode pedir ou tocar de novo."
                    : "Bluetooth não liberado. Para mudar: Configurações, Aplicativos, Winee, Permissões.");
            return;
        }
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) begin();
        else Log.add("Sem o microfone eu não consigo ouvir você.");
    }

    @SuppressLint("BatteryLife")
    private void keepAlive() {
        if (!getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
    }

    private void refresh() {
        if (rest.getVisibility() == View.VISIBLE) {
            // She answered or obeyed: the screen comes back. Never over the lock screen, where the notes would show.
            if (BrainService.active <= restedAt
                    || getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) { rest.invalidate(); return; }
            awake();
            return;
        }
        BrainService b = brain();
        BrainService.State s = b == null ? BrainService.State.STARTING : b.state();
        boolean muted = b != null && b.muted();
        boolean elsewhere = s == BrainService.State.ELSEWHERE;
        mic.setText(muted || elsewhere ? "Ligar microfone" : "Desligar microfone");
        status.setText(new String[]{"Iniciando...", "Microfone desligado", "Ouvindo só pelo " + (b == null || b.onlyThere() == null ? "PC" : BrainService.place(b.onlyThere().id)), "Ouvindo", "Um instante...",
                "Ouvindo", "Fazendo...", "Falando"}[s.ordinal()]);
        boolean dark = b != null && b.night(), red = b != null && b.fury();
        Skin skin = Skin.of(dark, red);
        if (skin != Skin.now) skin.wear(this, (View) content.getParent());
        orb.show(s == BrainService.State.MUTED || elsewhere ? skin.off : s == BrainService.State.LISTENING
                        || s == BrainService.State.WAITING ? skin.ears : skin.accent,
                s.ordinal() >= BrainService.State.CONNECTING.ordinal(), s == BrainService.State.SPEAKING);
        night.show(dark);
        fury.show(red);
        hours.show(b != null && b.modes.from() >= 0);
        gauge.percent(b == null || b.usage == null ? -1 : b.usage.total());
        if (Day.askCalendar) {
            Day.askCalendar = false;
            if (!getSystemService(android.app.KeyguardManager.class).isKeyguardLocked())
                requestPermissions(new String[]{Manifest.permission.READ_CALENDAR}, 2);
        }
        if (Near.ask) {
            Near.ask = false;
            if (Build.VERSION.SDK_INT >= 31 && !getSystemService(android.app.KeyguardManager.class).isKeyguardLocked())
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 3);
        }
        StringBuilder names = new StringBuilder();
        if (b != null && b.link != null)
            for (Link.Peer p : b.link.connected()) names.append(names.length() > 0 ? ", " : "").append(p.name);
        String route = "";
        if (names.length() > 0) {
            org.json.JSONObject r = b.route(false);
            route = "\nMicrofone: " + (muted && !elsewhere ? "desligado aqui" : BrainService.place(r.optString("mic")))
                    + "   Resposta: " + BrainService.place(r.optString("voice"));
        }
        String next = Reminders.next(this);
        peers.setText((names.length() > 0 ? "Conectado: " + names + route : "Nenhum computador conectado")
                + (next.isEmpty() ? "" : "\n" + next));
        log.setText(Log.text());
        scroll.post(() -> scroll.scrollTo(0, log.getHeight()));      // fullScroll would take the focus from what is being typed
    }

    private void showCode() {
        if (brain() == null || brain().link == null) return;
        TextView t = label(brain().link.newCode(), 26, Skin.Role.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(24), dp(10), dp(10));
        dialog().setTitle("Código de pareamento").setView(t)
                .setMessage("No computador, abra a Winee, vá em Controles, “Parear celular”, e digite este código. "
                        + "Ele vale por 5 minutos e só uma vez.")
                .setPositiveButton("Fechar", null).show();
    }

    // ── the notes ───────────────────────────────────────────────────────────

    private void showPages() {
        Store store = Store.get(this);
        Panels.notes(this, new Panels.Notes() {
            @Override public List<String> pages() { return store.allPages(); }
            @Override public String read(String path) { try { return store.readPage(path); } catch (IOException e) { return "Não abri a página: " + e.getMessage(); } }
            @Override public Runnable create() { return MainActivity.this::newPage; }
            @Override public Runnable edit(String path) { return () -> MainActivity.this.edit(path); }
        });
    }

    private void newPage() {
        EditText name = field("Nome da página");
        dialog().setTitle("Nova página").setView(name).setNegativeButton("Cancelar", null)
                .setPositiveButton("Criar", (x, w) -> {
                    String n = name.getText().toString().replaceAll("[\\\\/:*?\"<>|]", " ").trim();
                    if (n.isEmpty() || n.startsWith(".")) return;
                    Store store = Store.get(this);
                    String path = "02-Wiki/" + n + ".md";
                    try {
                        if (!store.pages().contains(path)) store.writePage(path, "# " + n + "\n");
                        edit(path);
                    } catch (IOException e) { Log.add(String.valueOf(e.getMessage())); }
                }).show();
    }

    private void edit(String path) {
        Store store = Store.get(this);
        try {
            String before = store.readPage(path);
            EditText t = field("");
            t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            t.setMinLines(10);
            t.setGravity(Gravity.TOP);
            t.setText(before);
            dialog().setTitle(path.substring(path.lastIndexOf('/') + 1, path.length() - 3)).setView(t)
                    .setNegativeButton("Fechar", null).setPositiveButton("Salvar", (x, w) -> {
                        String now = t.getText().toString();
                        if (now.equals(before)) return;
                        try {
                            store.writePage(path, now);
                            Log.add("Página salva. Vai para o PC e o notebook quando estiverem ligados.");
                        } catch (IOException e) { Log.add("Não salvei: " + e.getMessage()); }
                    }).show();
        } catch (IOException e) { Log.add("Não abri a página: " + e.getMessage()); }
    }

    // ── the profiles ────────────────────────────────────────────────────────

    private void showProfiles() {
        BrainService b = brain();
        if (b == null || b.profiles == null) return;
        List<String> ids = b.profiles.ids();
        String[] names = new String[ids.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = b.profiles.name(ids.get(i)) + (b.profiles.isAdmin(ids.get(i)) ? " (este aparelho)" : "")
                    + (b.profiles.hasPassword(ids.get(i)) ? "" : ": sem senha");
        dialog().setTitle("Perfis. Endereço da central: " + Link.address()).setNegativeButton("Fechar", null)
                .setNeutralButton("Passar a Winee", (x, w) -> passOn())
                .setItems(names, (x, i) -> profile(ids.get(i))).show();
    }

    /** The guest app, to a paired phone: the whole of it, or only the newer version. */
    private void passOn() {
        if (!Pass.allowed(this)) { requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 3); return; }
        dialog().setTitle("Passar a Winee por Bluetooth").setNegativeButton("Cancelar", null)
                .setItems(new String[]{"Instalar em um celular que ainda não tem", "Passar só a atualização"}, (x, i) -> Pass.ask(this, i == 1, (to, update) -> {
                    BrainService b = brain();
                    if (b == null || b.profiles == null) return;
                    new Thread(() -> {
                        String r = Near.send(b, to, update, false);
                        Log.add(r.startsWith("ok") ? "Bluetooth: enviando para " + Pass.name(to) + ". A pessoa precisa aceitar na tela dela." : "Bluetooth: " + r.replace("failed: ", "") + ".");
                    }).start();
                })).show();
    }

    private void profile(String id) {
        Profiles all = brain().profiles;
        AlertDialog.Builder d = dialog().setTitle("Perfil " + all.name(id)).setNegativeButton("Fechar", null)
                .setPositiveButton(all.hasPassword(id) ? "Trocar senha" : "Criar senha", (x, w) -> newPassword(id));
        if (all.isAdmin(id)) d.setMessage("É o seu perfil, o administrador. A senha só serve para entrar nele por outro "
                + "celular; sem senha, ninguém entra.");
        else d.setMessage("As memórias ficam em 03-Perfis, no seu Obsidian.").setNeutralButton("Apagar perfil", (x, w) ->
                dialog().setTitle("Apagar o perfil " + all.name(id) + "?").setMessage("A pessoa perde o acesso, e as memórias "
                        + "dela saem daqui e do Obsidian dos computadores, para a lixeira.").setNegativeButton("Cancelar", null)
                        .setPositiveButton("Apagar", (y, z) -> new Thread(() -> {
                            try { if (brain() != null) brain().guests.remove(id); } catch (Exception e) { Log.add("Não apaguei: " + e.getMessage()); }
                        }).start()).show());
        d.show();
    }

    private void newPassword(String id) {
        EditText t = field("Senha nova");
        t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        dialog().setTitle("Senha do perfil " + brain().profiles.name(id)).setView(t).setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", (x, w) -> {
                    String said = t.getText().toString();
                    new Thread(() -> {
                        try { brain().guests.password(id, said); Log.add("Senha do perfil guardada."); }
                        catch (Exception e) { Log.add("Senha não guardada: " + e.getMessage()); }
                    }).start();
                }).show();
    }

    // ── small pieces ────────────────────────────────────────────────────────

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "?"; }
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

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
        root.addView(r, new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));
        return r;
    }

    private ModeButton mode(LinearLayout column, int kind, java.util.function.Consumer<BrainService> press) {
        ModeButton m = new ModeButton(this, kind);
        m.setOnClickListener(v -> { if (brain() != null && brain().guests != null) press.accept(brain()); });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(46), dp(46));
        p.setMargins(0, dp(5), 0, dp(5));
        column.addView(m, p);
        return m;
    }

    private Button button(LinearLayout row, String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setStateListAnimator(null);
        b.setPadding(0, 0, 0, 0);
        Skin.as(b, Skin.Role.BUTTON);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(50), 1);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        row.addView(b, p);
        return b;
    }
}
