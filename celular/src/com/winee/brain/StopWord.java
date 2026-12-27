package com.winee.brain;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * "Para" / "parar" said while she is speaking. The microphone hears her too, and
 * "para" is one of the commonest words she says, so what is being played is
 * recognised as well, moment by moment: a stop word counts only when she was not
 * saying one. Before that, Echo takes her voice out of the microphone.
 */
final class StopWord {
    private static final String GRAMMAR = "[\"para\",\"parar\",\"[unk]\"]";
    private static final int WAIT = 3, AFTER = 10;           // blocks of 100 ms around a stop word of hers

    private static final class Sound {
        final short[] mic; final double at;                  // no microphone: she finished
        Sound(short[] mic, double at) { this.mic = mic; this.at = at; }
    }

    private final BlockingQueue<Sound> queue = new ArrayBlockingQueue<>(200);
    private final Thread thread;
    private final Echo echo;
    private volatile boolean active;

    interface Volume { void lower(boolean on); }

    /** Someone seems to talk over her: she lowers her voice for a moment, as a person would, and hears them better. */
    private static final int LOW = 25, PAUSE = 40, KEPT = 30;
    private final Volume volume;
    private final double[] usual = new double[KEPT];       // how much of her is left after the filter, lately
    private int seen, over, low, pause;

    private void notice(short[] clean, short[] ref) {
        double c = level(clean), share = c / (level(ref) + 200);
        if (low > 0) { if (--low == 0) { volume.lower(false); pause = PAUSE; } return; }
        if (pause > 0) pause--;
        double[] s = Arrays.copyOf(usual, Math.min(seen, KEPT));
        Arrays.sort(s);
        over = s.length >= 8 && c > 300 && share > 3 * s[s.length / 2] ? over + 1 : 0;
        if (over == 0 || over > 25) usual[seen++ % KEPT] = share;
        if (over >= 2 && pause == 0) { low = LOW; volume.lower(true); android.util.Log.i("Winee", "para: alguem fala, voz mais baixa"); }
    }

    private void loud() {
        if (low > 0) volume.lower(false);
        low = pause = over = 0;
    }

    private static double level(short[] b) {
        double sum = 0;
        for (short v : b) sum += (double) v * v;
        return Math.sqrt(sum / Math.max(1, b.length));
    }

    StopWord(String modelPath, Echo echo, Volume volume, Runnable onStop) {
        this.echo = echo;
        this.volume = volume;
        thread = new Thread(() -> loop(modelPath, onStop), "StopWord");
        thread.start();
    }

    void close() { thread.interrupt(); }

    /** A block of the microphone and what was playing then (Echo.position). */
    void mic(short[] pcm16k, double at) { active = true; queue.offer(new Sound(pcm16k, at)); }

    void finished() {
        if (!active) return;
        active = false;
        queue.offer(new Sound(null, 0));
    }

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
        Ear mic = null, out = null;
        try (Model model = new Model(path)) {
            short[] micLeft = {}, refLeft = {};              // the filter works on whole steps of its own
            int hers = 0, waiting = 0;                       // blocks since she said one; until the user's counts
            while (true) {
                Sound s = queue.take();
                boolean stop = false;
                if (s.mic != null) {
                    if (mic == null) { mic = new Ear(model); out = new Ear(model); hers = AFTER; waiting = 0; }
                    short[] ref = echo.reference(s.at, s.mic.length);
                    hers = out.hear(ref) ? 0 : hers + 1;
                    short[] m = join(micLeft, s.mic), r = join(refLeft, ref);
                    int whole = m.length / Echo.B * Echo.B;
                    micLeft = Arrays.copyOfRange(m, whole, m.length);
                    refLeft = Arrays.copyOfRange(r, whole, r.length);
                    short[] played = Arrays.copyOf(r, whole), clean = echo.clean(Arrays.copyOf(m, whole), played);
                    notice(clean, played);
                    boolean said = mic.hear(clean);
                    if (said) android.util.Log.i("Winee", "para: ouvido, ela disse ha " + hers);
                    if (said && hers >= AFTER) waiting = WAIT;
                    if (hers == 0) waiting = 0;
                    else if (waiting > 0) stop = --waiting == 0;
                }
                if ((s.mic == null || stop) && mic != null) {
                    mic.r.close();
                    out.r.close();
                    mic = out = null;
                    loud();
                }
                if (stop) onStop.run();
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable e) {
            Log.add("O comando “para” não está disponível: " + e.getMessage());
        }
    }
}
