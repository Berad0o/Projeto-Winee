package com.winee.brain;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;

/** The brain: always on. From "Winee On" to "Winee Off" everything said near it is for Winee. */
public class BrainService extends Service implements Wake.Listener, Link.Host {
    enum State { STARTING, MUTED, ELSEWHERE, WAITING, CONNECTING, LISTENING, THINKING, SPEAKING }

    static volatile BrainService current;
    static volatile Runnable onState;
    /** When she last answered or obeyed: the resting screen gives way (MainActivity). */
    static volatile long active;
    static final String TOGGLE = "com.winee.brain.TOGGLE_MIC";

    private static final int BLOCK = 1600;               // 100 ms
    // Quiet that closes the connection; the next sentence goes on from there. Gemini drops it at 120 s.
    private static final long IDLE = 100_000, IDLE_NIGHT = 20_000, IDLE_MUTED = 15_000;
    private static final long TAIL = 800;                // the room still carries our voice

    Store store;
    Link link;
    private Tools tools;
    volatile Profiles profiles;
    volatile Guests guests;
    volatile Usage usage;
    Voices voices;
    private final ArrayDeque<short[]> sentence = new ArrayDeque<>();     // the last one said to her here, for Voices
    private long sentences;
    private final long since = System.currentTimeMillis();
    private volatile String speech = "";                 // where the Portuguese recogniser's files are
    private Wake wake;
    private volatile StopWord stopWord;
    private final Echo echo = new Echo();
    private volatile boolean flush;                      // what is in the speaker's buffer is not wanted
    private static final byte[] NOTHING = new byte[0];
    private volatile boolean generating;                 // more of the current answer is still to arrive
    private volatile boolean dropping;                   // and it was told to stop: thrown away
    private volatile Link.Peer playFor;                  // what plays here is this computer's answer
    private PowerManager.WakeLock cpu;
    private WifiManager.WifiLock wifi;
    private volatile boolean running;
    private volatile State state = State.STARTING;
    private final ExecutorService work = Executors.newCachedThreadPool();
    private final ExecutorService remote = Executors.newSingleThreadExecutor();   // our voice to the PC, in order

    // Sound given to the recogniser, the last seconds of it, by sample number.
    private final ArrayDeque<short[]> ring = new ArrayDeque<>();
    private volatile long fed, fedAtOn;                  // and where "Winee On" ended: nothing before it is sent

    private final Object session = new Object();
    private Live live;
    private volatile long lastActivity;
    private String resume;                               // goes on from the last conversation
    private long resumeAt;
    private final Ears ears = new Ears();
    private volatile long onAt;                          // when the microphone was turned on
    private volatile boolean muteNext;                   // she heard "Winee Off" herself: off once she finishes
    private volatile String modesOf = "";                 // the modes it was told about
    private volatile int toolsOf;                        // which list of tools the conversation was given
    private volatile String lead = "pc";                 // of the computers that hear the same, the one that answers
    private volatile int toolsRunning;
    private volatile long spokeAt, hereUntil;            // last sound of an answer; and until when it must be heard here
    private volatile long pinUntil;                      // the PC waits for the spoken PIN
    private final java.util.concurrent.atomic.AtomicInteger pinTurn = new java.util.concurrent.atomic.AtomicInteger();
    private final StringBuilder pinSaid = new StringBuilder();
    private volatile long pinAsked;                      // she spoke of the PIN: a number that follows is not logged
    private volatile boolean pinHeard;                   // what is about to be logged may carry it
    private volatile android.speech.tts.TextToSpeech tts;
    private int modelAt;                                 // the rung of the models list in use
    private long modelSince;
    private final StringBuilder heard = new StringBuilder(), said = new StringBuilder();

    private AudioTrack track;
    private final LinkedBlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
    private volatile long playEnd;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        current = this;
        Alive.beat = android.os.SystemClock.elapsedRealtime();
        Alive.afterCrash(this);
        Alive.schedule(this, 5 * 60_000);
        Reminders.arm(this);
        store = Store.get(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("winee", "Winee ligada",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.add("Falta a permissão do microfone.");
            stopSelf();
            return;
        }
        running = true;
        cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "winee:brain");
        cpu.acquire();
        wifi = ((WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE))
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "winee:link");
        wifi.acquire();
        usage = new Usage(getSharedPreferences("uso", MODE_PRIVATE));
        link = new Link(store);
        link.host = this;
        link.onPeers = () -> { watchPeers(); link.tellAll(route(false)); if (live == null && state != State.STARTING) set(rest()); changed(); };
        voices = new Voices(this);
        profiles = new Profiles(store, getSharedPreferences("perfis", MODE_PRIVATE));
        link.guests = guests = new Guests(this, store, profiles);
        link.start();
        store.onChange = () -> {
            try { link.tellAll(new JSONObject().put("t", "changed")); } catch (Exception ignored) { }
        };
        tools = new Tools(this, store, link);
        new Thread(this::play, "Speaker").start();
        Thread hours = new Thread(() -> {
            try { while (running) { modes.tick(); Thread.sleep(10_000); } } catch (InterruptedException ignored) { }
        }, "Hours");
        hours.setDaemon(true);
        hours.start();
        work.execute(() -> {
            try {
                String path = model("modelo"), pt = model("modelo-pt");
                if (!running) return;
                wake = new Wake(path, this);
                english = path;
                speech = pt;
                stopWord = new StopWord(pt, echo, this::heardStop, floor);
                new Thread(this::listen, "Mic").start();
                set(rest());
                if (android.os.SystemClock.elapsedRealtime() < 5 * 60_000) announce("Cérebro iniciado.");   // the phone itself was turned on
            } catch (Exception e) {
                Log.add("Não consegui começar: " + e.getMessage());
            }
        });
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && TOGGLE.equals(i.getAction()) && running) pressMic();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        current = null;
        endSession();
        if (wake != null) wake.stop();
        if (stopWord != null) stopWord.close();
        if (tts != null) tts.shutdown();
        if (link != null) link.stop();
        if (guests != null) guests.stop();
        if (cpu != null && cpu.isHeld()) cpu.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
        work.shutdownNow();
        remote.shutdownNow();
        changed();
        super.onDestroy();
    }

    State state() { return state; }

    boolean busy() { return state == State.SPEAKING || state == State.THINKING; }

    private void acted() { active = System.currentTimeMillis(); changed(); }

    private void set(State s) {
        if (state == s) return;
        android.util.Log.i("Winee", "estado: " + s);
        state = s;
        if (busy()) active = System.currentTimeMillis();
        getSystemService(NotificationManager.class).notify(1, notification());
        changed();
    }

    private void changed() {
        Runnable r = onState;
        if (r != null) r.run();
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent toggle = PendingIntent.getService(this, 1,
                new Intent(this, BrainService.class).setAction(TOGGLE), PendingIntent.FLAG_IMMUTABLE);
        boolean muted = muted();
        boolean elsewhere = state == State.ELSEWHERE;
        return new Notification.Builder(this, "winee").setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Winee").setContentText(elsewhere ? "Ouvindo só pelo PC." : muted
                        ? "Microfone desligado. Diga “Winee On”." : "Ouvindo. Diga “Winee Off” para desligar.")
                .setContentIntent(open).setOngoing(true).setShowWhen(false)
                .addAction(new Notification.Action.Builder(null, muted ? "Ligar microfone" : "Desligar microfone",
                        toggle).build()).build();
    }

    // ── who listens, who speaks ─────────────────────────────────────────────

    @Override public JSONObject route(boolean now) {
        JSONObject r = new JSONObject();
        try {
            r.put("t", "route").put("mic", chosen("route_mic", "todos")).put("voice", chosen("route_voice", "auto")).put("now", now)
                    .put("night", night()).put("fury", fury()).put("hours", modes.hours());
        } catch (org.json.JSONException ignored) { }
        return r;
    }

    /** The choice as it holds now: a computer that is away neither listens nor answers for the others. */
    private String chosen(String what, String otherwise) {
        String v = store.prefs.getString(what, otherwise);
        return v.matches("cerebro|todos|auto") || link != null && link.peer(v) != null ? v : otherwise;
    }

    @Override public void setRoute(String mic, String voice) {
        boolean mics = mic.matches("cerebro|todos") || link.knows(mic), voices = voice.matches("cerebro|todos|auto") || link.knows(voice);
        android.content.SharedPreferences.Editor e = store.prefs.edit();
        if (mics) e.putString("route_mic", mic);
        if (voices) e.putString("route_voice", voice);
        e.apply();
        if (mics && mic.matches("cerebro|todos") && muted()) {
            onAt = System.currentTimeMillis();
            store.prefs.edit().putBoolean("muted", false).apply();
        }
        if (mics) Log.add("Microfone: " + place(mic) + ".");
        if (voices) Log.add("Resposta: " + place(voice) + ".");
        active = System.currentTimeMillis();
        link.tellAll(route(mics));
        if (live == null) set(rest());
        changed();
    }

    final Modes modes = new Modes() {
        @Override JSONObject kept() {
            try {
                String s = store.prefs.getString("modes", "");
                return s.isEmpty() ? new JSONObject().put(NIGHT, store.prefs.getBoolean(NIGHT, false)).put(FURY, store.prefs.getBoolean(FURY, false))
                        : new JSONObject(s);
            } catch (org.json.JSONException e) { return new JSONObject(); }
        }
        @Override void keep(JSONObject m) {
            store.prefs.edit().putString("modes", m.toString()).apply();
            link.tellAll(route(false));
            BrainService.this.changed();
        }
        @Override void changed(String which, boolean on) {
            Log.add((which.equals(FURY) ? "Modo Fúria " : "Modo Noturno ") + (on ? "ligado." : "desligado."));
        }
    };

    boolean night() { return modes.night(); }

    boolean fury() { return modes.fury(); }

    /** What the open conversation was told of itself. */
    private String modes() { return night() + " " + fury() + " " + modes.hours(); }

    /** By the button nothing else tells the open conversation, so a new one begins. */
    void pressMode(String which) {
        boolean on = !modes.on(which), fury = which.equals(Modes.FURY);
        modes.set(which, on);
        work.execute(() -> {
            endSession();
            if (fury && !night()) type(on ? "(O usuário apertou o botão do modo fúria. Reaja com uma única frase curta, furiosa.)"
                    : "(O usuário desligou o modo fúria pelo botão. Diga uma única frase curta, já calma.)");
        });
    }

    private final java.util.Map<String, String> there = new java.util.HashMap<>();

    /** Says by name which computer left. A short loss of the network is nobody's concern. */
    private void watchPeers() {
        java.util.Map<String, String> now = new java.util.HashMap<>(), gone;
        for (Link.Peer p : link.connected()) if (p.id != null) now.put(p.id, p.name);
        synchronized (there) {
            gone = new java.util.HashMap<>(there);
            there.clear();
            there.putAll(now);
        }
        gone.keySet().removeAll(now.keySet());
        for (java.util.Map.Entry<String, String> g : gone.entrySet()) work.execute(() -> {
            // Only time with this phone on the Wi-Fi counts: without it, the one that left is the phone.
            for (int alone = 0; alone < 30; ) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                if (!running || link.peer(g.getKey()) != null) return;
                alone = onWifi() ? alone + 1 : 0;
            }
            announce(g.getValue() + " desconectado.");
        });
    }

    private boolean onWifi() {
        android.net.ConnectivityManager m = getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkCapabilities c = m.getNetworkCapabilities(m.getActiveNetwork());
        return c != null && c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI);
    }

    /** What starts or leaves, by its name. Never at night. "Berad0o" is said as it reads. */
    private void announce(String what) {
        if (!running || night() || !hears()) return;
        try {
            for (int i = 0; i < 150 && (generating || toolsRunning > 0 || System.currentTimeMillis() < playEnd); i++) Thread.sleep(200);
        } catch (InterruptedException e) { return; }
        if (!hears()) return;                              // turned off meanwhile
        type("(Aviso do aplicativo. Diga em voz alta só isto, sem acrescentar nada e sem usar ferramentas: "
                + what.replace("0o", "o") + ")");
    }

    static String place(String where) {
        switch (where) {
            case "pc": return "PC";
            case "notebook": return "Notebook";
            case "cerebro": return "Cérebro";
            case "auto": return "onde ouvir";
            default: return "todos";
        }
    }

    private java.util.List<Link.Peer> computers() {
        java.util.List<Link.Peer> all = new java.util.ArrayList<>();
        for (Link.Peer p : link.connected()) all.add(p);
        return all;
    }

    /** The one computer that listens alone, or null. While it is away this never holds, or nobody would. */
    Link.Peer onlyThere() { return link == null ? null : link.peer(store.prefs.getString("route_mic", "todos")); }

    boolean elsewhere() { return onlyThere() != null; }

    private State rest() {
        return elsewhere() ? State.ELSEWHERE : muted() ? State.MUTED : State.WAITING;
    }

    /** This microphone is open for requests right now. */
    @Override public boolean hears() { return !muted() && !elsewhere(); }

    /** A computer answers the sentence just heard. Those that heard it and do not are told to stay quiet. */
    private boolean pcAnswers() {
        java.util.List<Link.Peer> all = computers();
        java.util.List<java.util.concurrent.CompletableFuture<JSONObject>> asked = new java.util.ArrayList<>();
        for (Link.Peer p : all) asked.add(java.util.concurrent.CompletableFuture.supplyAsync(p::claims));
        long now = System.currentTimeMillis();
        Link.Peer takes = null;
        synchronized (turns) {
            java.util.List<Link.Peer> heard = new java.util.ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                JSONObject c = asked.get(i).join();
                if (c == null || !c.optBoolean("on") && !c.optBoolean("speaking")) continue;
                Link.Peer p = all.get(i);
                p.onSince = now - (long) (c.optDouble("age", 0) * 1000);
                heard.add(p);
                if (!Link.pcTakes(c, now - onAt)) continue;
                takes = takes == null || c.optBoolean("speaking") ? p : first(takes, p);
            }
            if (takes != null) lead = takes.id;
            for (Link.Peer p : heard) if (p != takes && !p.speaking) hush(p, now + 6000);
        }
        android.util.Log.i("Winee", "frase: " + (takes != null ? takes.id : "celular"));
        return takes != null;
    }

    private final Object turns = new Object();

    /** Two computers heard the same: the one turned on last, or, turned on together, the one that has been answering. */
    private Link.Peer first(Link.Peer a, Link.Peer b) {
        if (Math.abs(a.onSince - b.onSince) > 3000) return a.onSince > b.onSince ? a : b;
        return b.id.equals(lead) ? b : a;
    }

    /** With this phone's microphone off, the computers still have to settle it: each says when it hears someone. */
    @Override public void voice(Link.Peer p, long onFor) {
        long now = System.currentTimeMillis();
        synchronized (turns) {
            p.voiceAt = now;
            p.onSince = now - onFor;
            if (p.told) return;
            Link.Peer rival = null;
            for (Link.Peer o : computers()) {
                if (o == p) continue;
                if (o.speaking) { hush(p, now + 8000); return; }          // it hears the other one's answer
                if (o.told) { if (o.quietUntil > now) hush(o, now + 8000); }
                else if (now - o.voiceAt < 1500) rival = o;
            }
            Link.Peer wins = rival == null ? p : first(rival, p);
            if (rival != null) {
                hush(wins == p ? rival : p, now + 8000);
                android.util.Log.i("Winee", "computadores: " + wins.id);
            }
            lead = wins.id;
        }
    }

    private void hush(Link.Peer p, long until) {
        p.quietUntil = Math.max(p.quietUntil, until);
        if (!p.told) { p.told = true; talking(p, true); }
    }

    private void hushPc(long until) { for (Link.Peer p : computers()) hush(p, until); }

    /** Where a computer's own answer is to be heard: another computer, or null for this phone. */
    private Link.Peer passOn(Link.Peer from) {
        Link.Peer to = link.peer(chosen("route_voice", "auto"));
        return to == from ? null : to;
    }

    @Override public void endRemote(Link.Peer from) { Link.Peer to = passOn(from); if (to != null) send(to, "audio_end", null); }

    @Override public void playRemote(Link.Peer from, byte[] pcm) {
        Link.Peer to = passOn(from);
        lead = from.id;
        if (to != null) { to.playsFor = System.currentTimeMillis(); hush(to, to.playsFor + 3000); send(to, "audio", pcm); return; }
        playFor = from;
        playEnd = Math.max(System.currentTimeMillis() + 150, playEnd) + pcm.length / 48;
        out.add(pcm);
        active = System.currentTimeMillis();               // the resting screen gives way to her answer, whoever heard it
        if (live == null) set(State.SPEAKING);             // block() ends it once the sound is over
    }

    @Override public void stopRemote(Link.Peer from) {
        Link.Peer to = passOn(from);
        if (to != null) send(to, "audio_stop", null); else silence();
    }

    long minutesOn() { return (System.currentTimeMillis() - since) / 60_000; }

    /** Each piece by its name, and whether it is up. */
    String working() {
        String key = store.prefs.getString("gemini", "");
        return "Winee On e Winee Off: " + (wake != null ? "funcionando" : "ainda carregando") + "; comando para: "
                + (stopWord != null && stopWord.works() ? "funcionando" : "indisponível") + "; conversa pelo Gemini: "
                + (key.isEmpty() ? "falta a chave, que vem do PC" : modelAt > 0 ? "funcionando com o modelo reserva" : "funcionando")
                + "; Wi-Fi: " + (onWifi() ? "conectado" : "fora do ar");
    }

    @Override public void speaks(Link.Peer p, boolean on) {
        long now = System.currentTimeMillis();
        synchronized (turns) {
            p.speaking = on;
            if (now < playEnd + 300 || now - p.playsFor < 60_000 && !p.id.equals(lead)) return;     // it is not its own answer that it plays
            for (Link.Peer o : computers()) {
                if (o == p || o.speaking) continue;
                if (on) hush(o, now + 60_000); else if (o.told) o.quietUntil = now + 1000;
            }
        }
    }

    @Override public void used(long tokens) { usage.add(Usage.OWNER, tokens); changed(); }

    /** "Para" was said here. When the PC is the one speaking, it knows whether that was her own word. */
    private void heardStop() {
        if (System.currentTimeMillis() < playEnd + 300 && (playFor != null || speaksOn("cerebro"))) {
            Log.add("Interrompida por voz.");
            stopTalking();
        } else for (Link.Peer p : computers()) if (p.speaking) send(p, "stop_heard", null);
    }

    private volatile String english = "";

    Switch switcher(java.util.function.Consumer<Boolean> said) { return speech.isEmpty() || english.isEmpty() ? null : new Switch(english, speech, said); }

    StopWord stopWord(Echo e, Runnable onStop) { return speech.isEmpty() ? null : new StopWord(speech, e, onStop, null); }

    String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException e) { return "?"; }
    }

    @Override public String command(String name, JSONObject args) {
        String value = args.optString("value");
        if (!name.matches("estado|quem_fala")) acted();
        try {
            switch (name) {
                case "estado": return hears() ? "on" : "off";
                case "sobre_voce": return tools.about();
                case "quem_fala": {                        // the last sentence heard at that computer
                    byte[] pcm = android.util.Base64.decode(args.optString("som"), 0);
                    short[] s = new short[Math.min(pcm.length / 2, 160_000)];
                    java.nio.ByteBuffer.wrap(pcm).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s);
                    return voices.who(s);
                }
                case "uso": return usage.forOwner(profiles).toString();
                case "ouvi_para":                          // heard at the PC while this phone spoke
                    StopWord mine = stopWord;
                    if (mine != null && mine.hers()) return "status=ignored it was her own word";
                    Log.add("Interrompida por voz.");
                    stopTalking();
                    return "status=done";
                case "lembrete": case "lista": case "agenda": case "resumo_do_dia": case "modo": return tools.run(name, args);
                case "volume": return "status=done " + tools.run("volume_celular", new JSONObject().put("percent", value));
                case "parar": stopTalking(); return "status=done";
                case "microfone_ligar":
                    if (elsewhere()) setRoute("todos", ""); else setMuted(false);
                    return "status=done microphone=on";
                case "microfone_desligar":
                    setMuted(true);
                    return "status=done microphone=off";
                case "falar":
                    if (value.length() > 500) return "status=failed reason=\"too long\"";
                    type("(Recado mandado pelo computador. Diga em voz alta, só isto e sem fazer mais nada: " + value + ")");
                    return "status=done the phone is saying it";
                default: return "status=failed reason=\"unknown command\"";
            }
        } catch (Exception e) { return "status=failed reason=\"" + e.getMessage() + "\""; }
    }

    private volatile boolean holding;                    // she stopped in the middle to hear who spoke over her
    private volatile long heldAt, heldFrom;

    private final StopWord.Floor floor = new StopWord.Floor() {
        @Override public boolean hold() {
            long now = System.currentTimeMillis();
            AudioTrack t = track;
            // Heard at a computer too, only half of her would fall silent.
            if (t == null || now > playEnd || speaksOn("pc") || playFor == null && !speaksOn("cerebro")) return false;
            long from = echo.now(t);
            if (from < 0) return false;
            // Not paused: that sets the speaker's clock back, and her echo is no longer found by it.
            t.setVolume(0);
            heldFrom = from;
            heldAt = now;
            holding = true;
            out.add(NOTHING);                              // the speaker's thread may be waiting for more
            return true;
        }
        @Override public void go() {
            if (!holding) return;
            playEnd += 400;                                // the piece that went by unheard is said again
            holding = false;
        }
    };

    private void silence() {
        holding = false;
        out.clear();
        playEnd = 0;
        flush = true;
        out.add(NOTHING);                                  // wakes the speaker's thread, which empties it
    }

    /** Our voice, or null to say it is over, or stopped, on the computers where it is heard. */
    private void toPc(String kind, byte[] pcm) { for (Link.Peer p : speakers()) send(p, kind, pcm); }

    private java.util.List<Link.Peer> speakers() {
        String v = chosen("route_voice", "auto");
        if (v.equals("todos")) return computers();
        Link.Peer p = link.peer(v);
        return p == null ? java.util.Collections.emptyList() : java.util.Collections.singletonList(p);
    }

    private void send(Link.Peer pc, String kind, byte[] pcm) {
        remote.execute(() -> {
            try {
                JSONObject m = new JSONObject().put("t", kind);
                if (pcm != null) m.put("d", android.util.Base64.encodeToString(pcm, android.util.Base64.NO_WRAP));
                pc.send(m);
            } catch (Exception e) { pc.close(); }
        });
    }

    private boolean speaksOn(String where) {
        if (where.equals("cerebro") && System.currentTimeMillis() < hereUntil) return true;
        if (!where.equals("cerebro")) return !speakers().isEmpty();
        return chosen("route_voice", "auto").matches("auto|todos|cerebro");
    }

    // ── the microphone ──────────────────────────────────────────────────────

    boolean muted() { return store.prefs.getBoolean("muted", false); }

    void setMuted(boolean m) {
        if (m == muted()) return;
        if (!m) onAt = System.currentTimeMillis();
        store.prefs.edit().putBoolean("muted", m).apply();
        Log.add(m ? "Microfone desligado." : "Microfone ligado.");
        if (m) {
            endSession();
            // "Winee Off" itself was already sent: taken up again, the conversation would answer it.
            synchronized (session) { resume = null; }
        }
        chime(!m);
        active = System.currentTimeMillis();
        set(rest());
        changed();
        getSystemService(NotificationManager.class).notify(1, notification());
    }

    @SuppressLint("MissingPermission")
    private void listen() {
        while (running) {
            AudioRecord rec = null;
            try {
                int min = AudioRecord.getMinBufferSize(Wake.RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT);
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wake.RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, BLOCK * 8));
                rec.startRecording();
                if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                    throw new IOException("microfone ocupado");
                long frames = 0;
                while (running) {
                    short[] b = new short[BLOCK];
                    int n = 0;
                    while (n < BLOCK) {
                        int k = rec.read(b, n, BLOCK - n);
                        if (k <= 0) throw new IOException("microfone parou (" + k + ")");
                        n += k;
                    }
                    for (short v : b) if (v != 0) { Alive.beat = android.os.SystemClock.elapsedRealtime(); break; }   // refused, it is all zeros
                    block(b, System.currentTimeMillis() < playEnd + TAIL ? echo.position(rec, frames, BLOCK, track) : -1);
                    frames += BLOCK;
                }
            } catch (Exception e) {
                Log.add("Microfone: " + e.getMessage());
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { }
            } finally {
                if (rec != null) rec.release();
            }
        }
    }

    private void block(short[] b, double at) {
        long now = System.currentTimeMillis();
        if (holding) {                                     // what is left to say is as long as before
            at = -1;
            playEnd = Math.max(playEnd, now) + b.length / 16;
            if (now - heldAt > 3000) floor.go();
        }
        // Heard from the PC's speakers it comes a little later than from ours.
        boolean ours = now < playEnd + (speaksOn("pc") ? TAIL + 600 : TAIL);
        boolean here = !elsewhere(), open = here && !muted();
        StopWord stop = stopWord;
        if (ours) {
            ears.reset();
            // Always, like "Winee On": with this microphone off, with only the PC listening, and wherever she is heard.
            if (stop != null && now < playEnd + 300) stop.room(ears.room());
            if (stop != null && now < playEnd + 300 && playFor == null && !speaksOn("cerebro")) stop.aside(b);
            else if (stop != null && now < playEnd + 300) stop.mic(b, echo.reference(at, b.length), speaksOn("pc") ? 10 : 5, at >= 0);
            else if (stop != null) stop.finished();
            return;
        }
        boolean there = false;
        for (Link.Peer p : link.connected()) there |= p.speaking;
        if (stop != null) { if (there) stop.aside(b); else stop.finished(); }
        if (here) synchronized (session) {
            if (wake.feed(b)) {
                fed += b.length;
                ring.addLast(b);
                while (ring.size() > 100) ring.removeFirst();
            }
        }
        if (open) hear(b, now);
        else { ears.reset(); ears.learn(b); }
        if (state == State.SPEAKING) { lastActivity = now; set(live != null && open ? State.LISTENING : rest()); }
        if (toolsRunning > 0) return;
        for (Link.Peer p : link.connected()) if (p.told && now > p.quietUntil) synchronized (turns) { p.told = false; talking(p, false); }
        if (live != null && now - lastActivity > (toolsOf != link.toolsVersion || !modesOf.equals(modes()) ? 4000
                : !open ? IDLE_MUTED : night() ? IDLE_NIGHT : IDLE)) endSession();
    }

    private void hear(short[] b, long now) {
        Ears.Verdict v = ears.hear(b, this::pcAnswers);
        if (v == Ears.Verdict.HOLD) return;
        java.util.List<short[]> sound = ears.take();
        if (v == Ears.Verdict.THEIRS) return;
        if (v != Ears.Verdict.ROOM) synchronized (sentence) {
            if (v == Ears.Verdict.START) { sentence.clear(); sentences++; }
            for (short[] s : sound) sentence.addLast(s);
            while (sentence.size() > 100) sentence.removeFirst();
        }
        if (v != Ears.Verdict.ROOM) {
            lastActivity = now;
            for (Link.Peer p : link.connected()) if (p.told) hush(p, now + 6000);
        }
        synchronized (session) {
            if (live != null) { for (short[] s : sound) live.audio(s); return; }
            // The half second before it was noticed goes too, so no first word is cut.
            // At night only her name opens it (onName): a snore or the television does not.
            if (v == Ears.Verdict.START && !night()) startSession(Math.max(fedAtOn, fed - (long) (Ears.DECIDE + 5) * BLOCK), null);
        }
    }

    @Override public void onName(long from) {
        // Said too softly to be noticed as a sentence; otherwise the conversation is already open.
        if (muted() || elsewhere() || live != null || pcAnswers()) return;
        startSession(from, null);
    }

    @Override public void onCommand(boolean on) {
        if (elsewhere()) return;
        android.util.Log.i("Winee", on ? "ouvi Winee On" : "ouvi Winee Off");
        work.execute(() -> {
            muteNext = false;
            boolean was = muted();
            if (on) { onAt = System.currentTimeMillis(); fedAtOn = fed; }     // said again, it also makes this the one that answers
            setMuted(!on);
            if (!on || !was || live != null || pcAnswers()) return;
            startSession(-1, "(O usuário acabou de dizer “Winee On”: o microfone ligou e você está ativa. Diga só a "
                    + "frase que ele prefere para isso, se houver nas suas memórias; senão, “Estou ouvindo.”)");
        });
    }

    /** The button: here means here too, even when only the PC was listening. */
    void pressMic() {
        if (elsewhere()) setRoute("todos", "");
        else setMuted(!muted());
    }

    // ── the conversation ────────────────────────────────────────────────────

    /** A reminder came due: a ring, then her voice; the phone's own voice when there is no internet. */
    void remind(String say) {
        acted();
        work.execute(() -> {
            synchronized (this) {                          // one at a time
                android.media.AudioManager m = getSystemService(android.media.AudioManager.class);
                int music = android.media.AudioManager.STREAM_MUSIC, was = m.getStreamVolume(music);
                int least = Math.round(m.getStreamMaxVolume(music) * 0.4f);
                try {
                    for (int i = 0; i < 300 && (generating || System.currentTimeMillis() < playEnd); i++) Thread.sleep(200);
                    if (was < least) m.setStreamVolume(music, least, 0);
                    for (int i = 0; i < 3; i++) { chime(true); Thread.sleep(450); }
                    long asked = System.currentTimeMillis();
                    hereUntil = asked + 45_000;
                    type("(Aviso do aplicativo, na hora marcada pelo usuário. Diga em voz alta exatamente isto, sem "
                            + "acrescentar nada e sem usar ferramentas: " + say + ")");
                    for (int i = 0; i < 40 && spokeAt < asked; i++) Thread.sleep(200);
                    if (spokeAt < asked) { endSession(); offline(say); }
                    for (int i = 0; i < 150 && (generating || System.currentTimeMillis() < playEnd); i++) Thread.sleep(200);
                } catch (InterruptedException ignored) {
                } finally {
                    hereUntil = 0;
                    if (was < least) m.setStreamVolume(music, was, 0);
                }
            }
        });
    }

    private void offline(String say) throws InterruptedException {
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        if (tts == null) tts = new android.speech.tts.TextToSpeech(this, status -> ready.countDown());
        else ready.countDown();
        ready.await(6, java.util.concurrent.TimeUnit.SECONDS);
        tts.setLanguage(new java.util.Locale("pt", "BR"));
        playEnd = System.currentTimeMillis() + 1500 + say.length() * 90L;      // so she does not take it for the user
        int r = tts.speak(say, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "lembrete");
        Log.add(r == android.speech.tts.TextToSpeech.SUCCESS ? "Sem internet: avisei com a voz do celular."
                : "Sem internet e sem voz: o aviso ficou na tela.");
    }

    private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile("\\d|\\b(zero|uma?|dois|duas|tres"
            + "|quatro|cinco|seis|meia|sete|oito|nove|dez|onze|doze|treze|[cq]uatorze|quinze|deze\\w+|vinte|\\w+enta|trinta"
            + "|cem|cento|\\w+entos|mil)\\b");

    /** While the PC waits for the PIN, each whole sentence goes to it: the PC judges it, not the model. */
    private void pinHear(String t) {
        synchronized (pinSaid) { pinSaid.append(t); }
        int turn = pinTurn.incrementAndGet();
        work.execute(() -> {
            try {
                Thread.sleep(1200);
                if (turn != pinTurn.get()) return;
                String said;
                synchronized (pinSaid) { said = pinSaid.toString(); pinSaid.setLength(0); }
                if (!NUMBER.matcher(Store.fold(said)).find()) return;
                String r = "";
                // The network may be gone just now: it comes back in seconds, and an unanswered PIN looks like a wrong one.
                for (int i = 0; i < 60 && !r.matches("(?s)(ok|again|cancel|none).*") && !r.contains("not available"); i++) {
                    Link.Peer pc = link.peer(tools.asked);
                    if (pc == null) { Thread.sleep(250); continue; }
                    try { r = pc.call("pin", new JSONObject().put("text", said)); } catch (Exception e) { r = ""; Thread.sleep(250); }
                }
                // A program opened before the PIN existed: it goes on running the old one until it is opened again.
                if (r.contains("not available")) r = "cancel: a Winee aberta no computador é de uma versão antiga, que não conhece o PIN. "
                        + "Nada foi feito. Peça para ele fechar e abrir a Winee lá; desta vez, só clicando na tela do computador.";
                if (r.isEmpty() || r.startsWith("status=")) r = "cancel: não consegui falar com o computador; nada foi feito.";
                if (!r.startsWith("ok") && !r.startsWith("again") && !r.startsWith("cancel")) return;
                if (!r.startsWith("again")) pinUntil = 0;
                Log.add("PIN: " + (r.startsWith("ok") ? "certo." : r.contains("errado") ? "errado." : r.contains("antiga") ? "a Winee do computador precisa ser fechada e aberta." : "sem resposta do computador."));
                for (int i = 0; i < 15 && System.currentTimeMillis() < playEnd; i++) Thread.sleep(200);
                type("(Aviso do aplicativo, que conferiu o PIN: " + r + " Diga isso em uma frase curta, sem citar número."
                        + (r.startsWith("cancel") ? " Esse pedido acabou: se ele pedir de novo, chame a ferramenta de novo.)" : ")"));
            } catch (InterruptedException ignored) {
            } catch (Exception e) { Log.add("PIN: " + e.getMessage()); }
        });
    }

    private long sentenceNow() { synchronized (sentence) { return sentences; } }

    private short[] sentence() {
        synchronized (sentence) {
            short[] all = new short[sentence.size() * BLOCK];
            int i = 0;
            for (short[] s : sentence) { System.arraycopy(s, 0, all, i, s.length); i += s.length; }
            return all;
        }
    }

    String who() throws org.json.JSONException { return voices.who(sentence()); }

    String learnVoice(String action, String name) throws org.json.JSONException { return voices.learn(action, name, sentence(), sentenceNow()); }

    void type(String text) { work.execute(() -> startSession(-1, text)); }

    /** The button, or "para". She falls silent and goes on listening, at once. */
    void stopTalking() {
        dropping = generating;
        silence();
        if (tts != null) tts.stop();
        playEnd = System.currentTimeMillis() - TAIL + 350;     // only what the speaker still holds is left in the room
        lastActivity = System.currentTimeMillis();
        if (state == State.SPEAKING) set(live != null && hears() ? State.LISTENING : rest());
        toPc("audio_stop", null);
        Link.Peer theirs = playFor;
        if (theirs != null) send(theirs, "stop", null);
        if (state == State.THINKING || state == State.CONNECTING) endSession();
    }

    /** The last turn came from the application, not from the user. */
    private volatile boolean unasked;

    /** A microphone is opened by the user: never in a turn nobody asked for. */
    private boolean opensUnasked(String tool, JSONObject a) {
        return unasked && (tool.equals("onde_ouvir") && !(a.optString("mic") + a.optString("voice")).isEmpty()
                || tool.equals("pc_microphone") && a.optString("state").equals("on"));
    }

    private void startSession(long from, String text) {
        unasked = text != null && text.matches("(?s)\\((Aviso do aplicativo|Recado mandado).*");
        synchronized (session) {
            if (live != null) {
                lastActivity = System.currentTimeMillis();
                if (text != null) live.text(text);
                return;
            }
            String key = store.prefs.getString("gemini", "");
            if (key.isEmpty()) { Log.add("Falta parear com o PC: a chave do Gemini vem de lá."); return; }
            try {
                if (System.currentTimeMillis() - resumeAt > 6_000_000) resume = null;
                toolsOf = link.toolsVersion;
                if (!modesOf.equals(modes())) resume = null;       // taken up again, it would keep the old manner
                modesOf = modes();
                generating = dropping = false;
                Conversation c = new Conversation(from, text, resume);
                String[] models = models();
                // A model out of quota is tried again after an hour.
                if (modelAt >= models.length || System.currentTimeMillis() - modelSince > 3_600_000) {
                    if (modelAt > 0) c.resumed = resume = null;    // another model's
                    modelAt = 0;
                }
                live = c.live = new Live(key, models[modelAt],
                        store.prefs.getString("voice", "Achernar"), tools.prompt(), tools.declarations(), c.resumed, c);
                if (text != null) live.text(text);
                else {
                    // The whole sentence that carried the name, so "Winee, abre o Chrome" works at once.
                    long at = fed;
                    for (short[] b : ring) at -= b.length;
                    for (short[] b : ring) {
                        if (at + b.length > from) live.audio(b);
                        at += b.length;
                    }
                }
                lastActivity = System.currentTimeMillis();
                live.open();
            } catch (Exception e) {
                Log.add("Conversa: " + e.getMessage());
                live = null;
                return;
            }
        }
        set(State.CONNECTING);
    }

    private String[] models() {
        return store.prefs.getString("model", "models/gemini-4-live").split(",");
    }

    private void endSession() {
        Live l;
        synchronized (session) { l = live; live = null; }
        if (l == null) return;
        l.close();
        flushLog();
        set(rest());
    }

    private void talking(Link.Peer pc, boolean on) {
        remote.execute(() -> {                             // in order: on, then off
            try { pc.send(new JSONObject().put("t", "talking").put("on", on)); } catch (Exception e) { pc.close(); }
        });
    }

    private void flushLog() {
        synchronized (heard) {
            boolean pin = (pinHeard || System.currentTimeMillis() < pinAsked) && NUMBER.matcher(Store.fold(heard.toString())).find();
            pinHeard = false;
            if (Store.fold(said.toString()).matches("(?s).*\\b(pin|senha)\\b.*")) pinAsked = System.currentTimeMillis() + 90_000;
            if (heard.length() > 0) Log.add("Você: " + (pin ? "••••" : heard.toString().trim()));
            if (said.length() > 0) Log.add("Winee: " + said.toString().trim());
            heard.setLength(0);
            said.setLength(0);
        }
    }

    private final class Conversation implements Live.Listener {
        Live live;
        private final long from;
        private final String text;
        private volatile boolean ready;

        private String resumed;

        Conversation(long from, String text, String resumed) { this.from = from; this.text = text; this.resumed = resumed; }

        private boolean mine() { return live == BrainService.this.live; }

        @Override public void onReady() {
            if (!mine()) return;
            ready = true;
            lastActivity = System.currentTimeMillis();
            set(muted() || elsewhere() ? State.THINKING : State.LISTENING);
        }

        @Override public void onHandle(String handle) {
            synchronized (session) { if (mine()) { resume = handle; resumeAt = System.currentTimeMillis(); } }
        }

        @Override public void onAudio(byte[] pcm) {
            if (!mine()) return;
            generating = true;
            if (dropping) return;
            spokeAt = System.currentTimeMillis();
            playFor = null;
            long now = System.currentTimeMillis();
            playEnd = Math.max(now + 150, playEnd) + pcm.length / 48;
            lastActivity = playEnd;
            hushPc(playEnd + 1000);                        // or it would answer our voice
            if (speaksOn("cerebro")) out.add(pcm);
            if (speaksOn("pc")) toPc("audio", pcm);
            set(State.SPEAKING);
        }

        @Override public void onHeard(String t) {
            lastActivity = Math.max(lastActivity, System.currentTimeMillis());
            unasked = false;
            synchronized (heard) { heard.append(t); }
            if (System.currentTimeMillis() < pinUntil) { pinHeard = true; pinHear(t); }
        }

        @Override public void onUsage(long tokens) {
            usage.add(Usage.OWNER, tokens);
            android.util.Log.i("Winee", "uso: " + tokens + ", " + usage.total() + "%");
            changed();
        }

        @Override public void onSaid(String t) { synchronized (heard) { said.append(t); } }

        @Override public void onTurnComplete() {
            generating = dropping = false;
            flushLog();
            for (Link.Peer p : link.connected()) p.quietUntil = Math.max(playEnd, System.currentTimeMillis()) + 1000;
            if (speaksOn("pc")) toPc("audio_end", null);
            if (muteNext && toolsRunning == 0) work.execute(() -> {
                muteNext = false;
                try { Thread.sleep(Math.max(0, playEnd - System.currentTimeMillis())); } catch (InterruptedException e) { return; }
                setMuted(true);
            });
        }

        @Override public void onInterrupted() { generating = dropping = false; out.clear(); silence(); playEnd = System.currentTimeMillis(); if (speaksOn("pc")) toPc("audio_stop", null); }

        @Override public void onTool(String id, String name, JSONObject args) {
            synchronized (session) { toolsRunning++; }
            set(State.THINKING);
            Log.add("Ação: " + name);
            work.execute(() -> {
                try {
                    boolean off = name.equals("desligar_microfone");
                    // Right after "Winee On" she can take the end of that very phrase for "Winee Off".
                    boolean early = off && System.currentTimeMillis() - onAt < 6000;
                    if (off && !early) muteNext = true;
                    String r = early ? "status=ignored o usuário acabou de LIGAR o microfone; ele continua ligado. Não comente isso."
                            : off ? "status=done o microfone desliga assim que você terminar de falar"
                            : opensUnasked(name, args) ? "status=refused o usuário não pediu isso; nada mudou. Não comente." : tools.run(name, args);
                    if (r.contains("[CONFIRMATION_PENDING]")) pinUntil = System.currentTimeMillis() + 90_000;
                    if (r.contains("failed")) android.util.Log.i("Winee", name + ": " + r);
                    live.toolResult(id, name, r);
                } finally {
                    synchronized (session) { toolsRunning--; }
                    lastActivity = System.currentTimeMillis();
                }
            });
        }

        @Override public void onClosed(String reason) {
            if (reason == null || !mine()) return;
            if (!ready && resumed != null) {               // it no longer knows that conversation: a new one
                work.execute(() -> {
                    synchronized (session) {
                        if (!mine()) return;
                        BrainService.this.live = null;
                        resume = null;
                    }
                    startSession(from, text);
                });
                return;
            }
            // Refused before it began (quota, model gone): the next model gets the same sentence.
            if (!ready && reason.matches("(?s)(1008|1011|1013) .*") && modelAt + 1 < models().length) {
                Log.add("Modelo de voz indisponível, usando o reserva.");
                work.execute(() -> {
                    synchronized (session) {
                        if (!mine()) return;
                        BrainService.this.live = null;
                        modelAt++;
                        modelSince = System.currentTimeMillis();
                    }
                    startSession(from, text);
                });
                return;
            }
            long now = System.currentTimeMillis();
            // Gemini ends every connection after a while. Between sentences that is nobody's concern.
            if (reason.contains("quota")) usage.refused();
            if (reason.contains("quota")) Log.add("A cota do Gemini acabou por agora.");
            else if (!ready || now < playEnd || now - lastActivity < 8000) Log.add("A conversa caiu: " + reason);
            else android.util.Log.i("Winee", "conversa fechada: " + reason);
            work.execute(BrainService.this::endSession);
        }
    }

    // ── the speaker ─────────────────────────────────────────────────────────

    private void play() {
        int rate = 24000;
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(rate / 2).build();
        track.play();
        try {
            byte[] next = null;
            while (running) {
                byte[] b = next != null ? next : out.take();
                next = null;
                empty();
                whileHeld();
                for (int i = 0; i < b.length && !flush; i += 960) {      // 20 ms at a time: a stop is a stop
                    put(b, i, Math.min(960, b.length - i));
                }
                if (empty()) continue;
                next = out.poll(120, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (next == null) {                        // push the last piece out of the buffer
                    put(new byte[rate / 5], 0, rate / 5);
                }
            }
        } catch (InterruptedException ignored) {
        } finally {
            track.release();
        }
    }

    private void put(byte[] b, int from, int n) {
        whileHeld();
        if (n == 0 || flush) return;
        echo.played(b, from, n);
        track.write(b, from, n);
    }

    /** Silence for as long as she is held; then from the syllable at which it began. */
    private void whileHeld() {
        if (!holding) return;
        long upTo = echo.written(), from = heldFrom;
        byte[] quiet = new byte[960];
        while (holding && running && !flush) { echo.played(quiet, 0, 960); track.write(quiet, 0, 960); }
        if (flush) return;                                 // told to stop: empty() gives the volume back
        track.setVolume(1);
        byte[] b = echo.again(from, upTo);
        for (int i = 0; i < b.length && !flush; i += 960) { int n = Math.min(960, b.length - i); echo.played(b, i, n); track.write(b, i, n); }
    }

    /** Throws away what the speaker still holds, if it was told to stop. */
    private boolean empty() {
        if (!flush) return false;
        flush = false;
        track.pause();
        track.flush();
        track.setVolume(1);
        echo.flushed();
        track.play();
        return true;
    }

    private void chime(boolean up) {
        int n = 2160;                                      // 90 ms a note
        byte[] b = new byte[n * 4];
        double[] notes = up ? new double[]{660, 990} : new double[]{660, 440};
        for (int i = 0; i < 2 * n; i++) {
            int k = i % n;
            double fade = Math.min(1, Math.min(k, n - k) / 290.0);
            short v = (short) (Math.sin(2 * Math.PI * notes[i / n] * k / 24000) * fade * 5500);
            b[2 * i] = (byte) v;
            b[2 * i + 1] = (byte) (v >> 8);
        }
        playEnd = Math.max(System.currentTimeMillis() + 150, playEnd) + b.length / 48;
        out.add(b);
    }

    // ── the recogniser's files ──────────────────────────────────────────────

    private String model(String name) throws IOException {
        File dir = new File(getFilesDir(), name);
        File done = new File(dir, ".pronto");
        if (!done.exists()) {
            Log.add("Preparando a escuta (só na primeira vez)...");
            copy(name, dir);
            new FileOutputStream(done).close();
        }
        return dir.getPath();
    }

    private void copy(String asset, File to) throws IOException {
        String[] children = getAssets().list(asset);
        if (children != null && children.length > 0) {
            to.mkdirs();
            for (String c : children) copy(asset + "/" + c, new File(to, c));
            return;
        }
        try (InputStream in = getAssets().open(asset); OutputStream o = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            for (int k; (k = in.read(b)) > 0; ) o.write(b, 0, k);
        }
    }
}
