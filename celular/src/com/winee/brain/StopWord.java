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
 */
final class StopWord {
    private static final String GRAMMAR = "[\"para\",\"parar\",\"[unk]\"]";
    private static final int WAIT = 2;                       // blocks of 100 ms for a word of hers to show up as such
    private static final java.util.Map<String, Model> SHARED = new java.util.HashMap<>();

    /** Kept for as long as the app runs: each is tens of megabytes, and every guest uses the same. */
    static synchronized Model model(String path) throws java.io.IOException {
        Model m = SHARED.get(path);
        if (m == null) SHARED.put(path, m = new Model(path));
        return m;
    }

    private static final class Sound {
        final short[] mic, ref; final int after;             // no microphone: she finished
        Sound(short[] mic, short[] ref, int after) { this.mic = mic; this.ref = ref; this.after = after; }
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

    StopWord(String modelPath, Echo echo, Runnable onStop) {
        this.echo = echo;
        thread = new Thread(() -> loop(modelPath, onStop), "StopWord");
        thread.start();
    }

    void close() { thread.interrupt(); }

    /** A block of the microphone, what was playing then, and for how many blocks after a stop word of hers one is taken for it. */
    void mic(short[] pcm16k, short[] ref, int after) { active = true; queue.offer(new Sound(pcm16k, ref, after)); }

    void finished() {
        if (!active) return;
        active = false;
        queue.offer(new Sound(null, null, 0));
    }

    boolean works() { return !broken; }

    /** She said one just now: another device that heard "para" heard her. */
    boolean hers() { return System.currentTimeMillis() - hersAt < 1800; }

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
        Ear mic = null, raw = null, out = null;
        try {
            Model model = model(path);
            short[] micLeft = {}, refLeft = {};              // the filter works on whole steps of its own
            int hers = 0, waiting = 0, age = 0;                       // blocks since she said one; until the user's counts
            while (true) {
                Sound s = queue.take();
                boolean stop = false;
                if (s.mic != null) {
                    if (mic == null) { mic = new Ear(model); raw = new Ear(model); out = new Ear(model); hers = 99; waiting = age = 0; }
                    age++;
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
                    boolean over = loud >= 5 && age > 40;      // the filter has settled, and this is far more than her
                    if (said && (hers >= s.after && (someone >= 1.5 || seen < 8) || over)) waiting = WAIT;
                    if (hers == 0 && !over) waiting = 0;
                    else if (waiting > 0) stop = --waiting == 0;
                }
                if ((s.mic == null || stop) && mic != null) {
                    mic.r.close();
                    raw.r.close();
                    out.r.close();
                    mic = raw = out = null;
                    forget();
                }
                if (stop) onStop.run();
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable e) {
            broken = true;
            Log.add("O comando “para” não está disponível: " + e.getMessage());
        } finally {
            if (mic != null) { mic.r.close(); raw.r.close(); out.r.close(); }
        }
    }
}
