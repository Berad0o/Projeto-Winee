package com.winee.brain;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * "Para" / "parar" said while she is speaking, always listened for, like "Winee On".
 * The microphone hears her too, and "para" is one of the commonest words she says,
 * so what is being played is recognised as well, moment by moment: a stop word
 * counts only when she was not saying one and more is heard than what is usually left
 * of her, or when it is far more. Before that, Echo takes her voice out of the microphone; what it was before
 * is listened to as well, but believed only with someone talking over her. One for this phone, and one for each guest's while she
 * speaks there; they share the model.
 *
 * Over her own loud voice most words are lost, whatever the filter does. But that someone
 * began to speak is noticed far more often than what was said. Then she holds her breath
 * for a second (Floor) and listens to a room without her: "para", or a person who goes on
 * speaking, ends the answer; otherwise she goes on from the same syllable. That is why
 * "Winee, para" works best, as with other speakers: the name makes her stop to hear the rest.
 */
final class StopWord {
    private static final String GRAMMAR = "[\"para\",\"parar\",\"oi ni para\",\"vinho para\",\"vim para\",\"rainha para\",\"[unk]\"]";     // "Winee, para", as this model hears it
    private static final int MUTE = 5;                       // blocks until her silence is heard: measured, 400 ms
    private static final int WAIT = 2;                       // blocks of 100 ms for a word of hers to show up as such
    private static final java.util.Map<String, Model> SHARED = new java.util.HashMap<>();

    /** Kept for as long as the app runs: each is tens of megabytes, and every guest uses the same. */
    static synchronized Model model(String path) throws java.io.IOException {
        Model m = SHARED.get(path);
        if (m == null) SHARED.put(path, m = new Model(path));
        return m;
    }

    interface Floor {
        /** Falls silent, keeping what is left to say. False if that cannot be done now. */
        boolean hold();
        void go();
    }

    /** Is someone speaking over her? Judged 16 ms at a time. */
    static final class Over {
        private static final double LOUD = 2.2, LEAST = 5, MOST = 12;               // times what is usually left of her after the filter
        private static final int STEPS = 5;
        private final double[] played = new double[20], share = new double[120], quiet = new double[200];
        private int n, shares, quiets, run;
        private double above = LEAST, strong;

        /** She stopped for nobody: it takes more next time. For someone: back to the start. */
        void right(boolean someone) { above = someone ? LEAST : Math.min(MOST, above * 1.35); }

        /** No doubt, a person close by: a word this clear is over before she is silent, and was meant. */
        boolean certain() { return strong >= MOST && loud && n > 1500; }     // and the filter knows her: 24 s of her voice

        private boolean loud;
        volatile double known;                               // told by who listened while she was quiet
        String why = "";                                     // for the log

        /** How loud the room is without her. */
        double room() {
            if (known > 0) return Math.max(25, known);
            if (quiets < 20) return 100;
            double[] s = Arrays.copyOf(quiet, Math.min(quiets, quiet.length));
            Arrays.sort(s);
            return Math.max(25, s[s.length / 5]);
        }

        private double usual() {
            if (shares <= 30) return 9;
            double[] s = Arrays.copyOf(share, Math.min(shares, share.length));
            Arrays.sort(s);
            return s[s.length / 2];
        }

        static double level(short[] b, int from) {
            double sum = 0;
            for (int i = from; i < from + Echo.B; i++) sum += (double) b[i] * b[i];
            return Math.sqrt(sum / Echo.B);
        }

        /** Whole steps of Echo.B; true when it was so at any moment in them. */
        boolean hear(short[] mic, short[] clean, short[] ref) {
            boolean yes = false;
            for (int o = 0; o + Echo.B <= clean.length; o += Echo.B) {
                double r = level(ref, o), c = level(clean, o);
                played[n++ % played.length] = r;
                double most = most(played), s = c / (most + 200);
                boolean gap = most < 60;                     // between two sentences of hers
                if (gap) quiet[quiets++ % quiet.length] = level(mic, o);
                boolean heard = c > Math.max(150, LOUD * room()), aside = gap && heard, over = !gap && heard && s > above * usual();
                run = aside || over ? run + 1 : Math.max(0, run - 1);
                if (!over || run > 60) share[shares++ % share.length] = s;     // it lasts: that is how it sounds now
                if (run >= STEPS && run <= 60) {
                    yes = true;
                    strong = aside ? MOST : s / usual();
                    loud = c > 5 * room() && c > 500 && (aside || most > 300);
                    why = (aside ? "no intervalo " : "") + Math.round(c) + ", ela " + Math.round(most) + ", sala " + Math.round(room()) + ", " + Math.round(s / usual()) + " vezes";
                }
            }
            if (yes) run = 0;
            return yes;
        }
    }

    private static final class Sound {
        final short[] mic, ref; final int after;             // no microphone: she finished
        final boolean known;                                 // what was playing is really known
        Sound(short[] mic, short[] ref, int after, boolean known) { this.mic = mic; this.ref = ref; this.after = after; this.known = known; }
    }

    private final BlockingQueue<Sound> queue = new ArrayBlockingQueue<>(200);
    private final Thread thread;
    private final Echo echo;
    private volatile boolean active, broken;
    private volatile long hersAt;

    // She does not lower her voice when someone talks over her: measured on the A32, the phone turns the
    // quieter sound up again by itself, and the filter no longer knows how loud she is.
    private static final int KEPT = 30;
    private final double[] playing = new double[4];        // the room goes on sounding a little after she pauses
    private final double[] usual = new double[KEPT];       // how much of her is left after the filter, lately
    private int seen, over, blocks;
    private final double[] lately = new double[7], loudly = new double[7];     // how far above the usual each of the last blocks was

    private void notice(short[] clean, short[] ref) {
        playing[blocks % playing.length] = level(ref);
        double c = level(clean), share = c / (most(playing) + 200);
        double more = c > 60 && seen >= 8 ? share / (middle() + 1e-6) : 0;
        lately[blocks % lately.length] = more;
        loudly[blocks++ % loudly.length] = c > 250 ? more : 0;
        over = seen >= 8 && c > 300 && share > 3 * middle() ? over + 1 : 0;
        if (over == 0 || over > 25) usual[seen++ % KEPT] = share;
    }

    private double middle() {
        double[] s = Arrays.copyOf(usual, Math.min(seen, KEPT));
        Arrays.sort(s);
        return s[s.length / 2];
    }

    private static double most(double[] of) { double m = 0; for (double d : of) m = Math.max(m, d); return m; }

    private void forget() {
        over = 0;
        Arrays.fill(lately, 0);
        Arrays.fill(loudly, 0);
    }

    private static double level(short[] b) {
        double sum = 0;
        for (short v : b) sum += (double) v * v;
        return Math.sqrt(sum / Math.max(1, b.length));
    }

    private final Floor floor;
    private final Over someoneOver = new Over();

    /** How loud the room is without her, from who listens to it all the time. */
    void room(double level) { someoneOver.known = level; }

    /** floor: null where she cannot be held. */
    StopWord(String modelPath, Echo echo, Runnable onStop, Floor floor) {
        this.echo = echo;
        this.floor = floor;
        thread = new Thread(() -> loop(modelPath, onStop), "StopWord");
        thread.start();
    }

    void close() { thread.interrupt(); }

    /** A block of the microphone, what was playing then, and for how many blocks after a stop word of hers one is taken for it. */
    void mic(short[] pcm16k, short[] ref, int after) { mic(pcm16k, ref, after, false); }

    void mic(short[] pcm16k, short[] ref, int after, boolean known) { active = true; queue.offer(new Sound(pcm16k, ref, after, known)); }

    /** She is speaking on another device: no echo of ours to weigh the word against. That device knows if it was her own. */
    void aside(short[] pcm) { active = true; queue.offer(new Sound(pcm, null, 0, false)); }

    void finished() {
        if (!active) return;
        active = false;
        queue.offer(new Sound(null, null, 0, false));
    }

    boolean works() { return !broken; }

    /** She said one just now: another device that heard "para" heard her. */
    boolean hers() { return System.currentTimeMillis() - hersAt < 2800; }

    private static final class Ear {
        final Recognizer r;
        int seen;
        Ear(Model m) throws java.io.IOException { r = new Recognizer(m, 16000, GRAMMAR); }

        boolean hear(short[] b) throws org.json.JSONException {
            boolean done = r.acceptWaveForm(b, b.length);
            String t = done ? new JSONObject(r.getResult()).optString("text")
                    : new JSONObject(r.getPartialResult()).optString("partial");
            int n = 0;
            for (String w : t.split(" ")) if (w.equals("para") || w.equals("parar")) n++;
            boolean fresh = n > seen;
            seen = done ? 0 : n;
            return fresh;
        }
    }

    private static short[] join(short[] a, short[] b) {
        short[] c = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, c, a.length, b.length);
        return c;
    }

    private void loop(String path, Runnable onStop) {
        Ear mic = null, raw = null, out = null, alone = null;     // alone: while she is held
        int held = 0, voice = 0, settle = 0;
        String heldLevels = "";
        boolean certain = false;
        try {
            Model model = model(path);
            short[] micLeft = {}, refLeft = {};              // the filter works on whole steps of its own
            int hers = 0, waiting = 0, age = 0;                       // blocks since she said one; until the user's counts
            while (true) {
                Sound s = queue.take();
                boolean stop = false;
                if (s.mic != null) {
                    if (mic == null) { mic = new Ear(model); raw = new Ear(model); out = new Ear(model); hers = 99; waiting = age = 0; }
                    if (s.ref == null) {
                        if (raw.hear(s.mic)) { android.util.Log.i("Winee", "para: ouvido, ela fala em outro aparelho"); stop = true; }
                        if (!stop) continue;
                    }
                    age++;
                    if (!stop && alone != null) {
                        held++;
                        heldLevels += " " + Math.round(level(s.mic));
                        if (held > MUTE && level(s.mic) > Math.max(150, Over.LOUD * someoneOver.room())) voice++;
                        boolean word = alone.hear(s.mic) | (mic.hear(s.mic) && hers + held >= s.after);     // begun before, it is ended here
                        if (word || voice >= 4) {
                            android.util.Log.i("Winee", (word ? "pausa: ouvi para" : "pausa: alguém continuou falando") + heldLevels);
                            stop = true;
                            someoneOver.right(true);
                        } else if (certain && held >= MUTE) {
                            android.util.Log.i("Winee", "pausa: foi claro" + heldLevels);
                            stop = true;
                            someoneOver.right(true);
                        } else if (held >= MUTE + (voice > 0 ? 14 : 10)) {
                            android.util.Log.i("Winee", "pausa: ninguém, ela continua" + heldLevels);
                            alone.r.close();
                            alone = null;
                            someoneOver.right(false);
                            settle = 5;
                            floor.go();
                        }
                        if (!stop) continue;
                    }
                    if (!stop && settle > 0) {               // the room still has the silence, and she begins again
                        settle--;
                        if (out.hear(s.ref)) { hers = 0; hersAt = System.currentTimeMillis(); } else hers++;
                        continue;
                    }
                    if (!stop) {
                    if (out.hear(s.ref)) { hers = 0; hersAt = System.currentTimeMillis(); } else hers++;
                    short[] m = join(micLeft, s.mic), r = join(refLeft, s.ref);
                    int whole = m.length / Echo.B * Echo.B;
                    micLeft = Arrays.copyOfRange(m, whole, m.length);
                    refLeft = Arrays.copyOfRange(r, whole, r.length);
                    short[] played = Arrays.copyOf(r, whole), clean = echo.clean(Arrays.copyOf(m, whole), played);
                    notice(clean, played);
                    double someone = most(lately), loud = most(loudly);
                    boolean loose = raw.hear(s.mic) && loud >= 4, said = mic.hear(clean) || loose;
                    if (said) android.util.Log.i("Winee", "para: ouvido, ela disse ha " + hers + ", alguem " + Math.round(someone) + ", fila " + queue.size());
                    boolean cut = floor != null && s.known && someoneOver.hear(Arrays.copyOf(m, whole), clean, played) && age > 35;       // the clocks settle in the first seconds
                    boolean over = loud >= 5 && age > 40;      // the filter has settled, and this is far more than her
                    if (said && (hers >= s.after && (someone >= 1.5 || seen < 8) || over)) waiting = WAIT;
                    if (hers == 0 && !over) waiting = 0;
                    else if (waiting > 0) stop = --waiting == 0;
                    if (!stop && waiting == 0 && floor != null && (cut || said && hers >= s.after)) {
                        if (floor.hold()) {
                            android.util.Log.i("Winee", "pausa: " + (cut ? "alguém falou por cima, " + someoneOver.why : "talvez para"));
                            alone = new Ear(model);
                            held = voice = 0;
                            certain = cut && someoneOver.certain();
                            heldLevels = "";
                        }
                    }
                    }
                }
                if ((s.mic == null || stop) && mic != null) {
                    mic.r.close();
                    raw.r.close();
                    out.r.close();
                    mic = raw = out = null;
                    if (alone != null) { alone.r.close(); alone = null; if (!stop) floor.go(); }
                    settle = 0;
                    forget();
                }
                if (stop) onStop.run();
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable e) {
            broken = true;
            Log.add("O comando “para” não está disponível: " + e.getMessage());
        } finally {
            if (alone != null) { alone.r.close(); floor.go(); }
            if (mic != null) { mic.r.close(); raw.r.close(); out.r.close(); }
        }
    }
}
