package com.winee.brain;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * Hears "Winee", "Winee On" and "Winee Off" on the phone itself. Until one of
 * them is heard, no sound leaves this class. Same recogniser and same spelling
 * as core/mic_voice.py on the PC.
 *
 * "On" and "Off" are looked at twice, as smart speakers do. The first look knows only those
 * few words, so anything alike becomes one of them ("coreana" was "Winee On"). The
 * second hears the same moment with all the words of the language to choose from, and has
 * to end up at something that sounds like the command, alone.
 */
final class Wake {
    interface Listener {
        /** from: index of the first sample of the utterance, in fed samples. */
        void onName(long from);
        /** On its own thread's time: it may take a moment. */
        void onCommand(boolean on);
    }

    static final int RATE = 16000;
    private static final String GRAMMAR =
            "[\"winnie on\",\"winnie off\",\"weenie on\",\"weenie off\",\"winnie\",\"weenie\",\"[unk]\"]";
    static final double NAME_CONF = 0.5, INSIDE_CONF = 0.75, COMMAND_CONF = 0.6;

    private final java.util.ArrayDeque<short[]> last = new java.util.ArrayDeque<>();      // six seconds
    private long fed;
    private Recognizer free;
    private final BlockingQueue<short[]> queue = new ArrayBlockingQueue<>(80);
    private final Listener listener;
    private volatile boolean running = true;
    private final Thread thread;

    Wake(String modelPath, Listener listener) {
        this.listener = listener;
        thread = new Thread(() -> loop(modelPath), "Wake");
        thread.start();
    }

    /** False when the recogniser is behind and the block was dropped. */
    boolean feed(short[] block) { return queue.offer(block); }

    void stop() { running = false; thread.interrupt(); }

    private void loop(String path) {
        try {
            Model model = StopWord.model(path);
            Log.add("Escuta local pronta.");
            long base = 0;
            Recognizer r = open(model);
            try {
                while (running) {
                    short[] b = queue.take();
                    boolean end = r.acceptWaveForm(b, b.length);
                    fed += b.length;
                    last.addLast(b);
                    if (last.size() > 60) last.removeFirst();
                    if (!end) continue;
                    judge(model, new JSONObject(r.getResult()).optJSONArray("result"), base);
                    if (fed - base > RATE * 600L) {       // its clock is a float: start over
                        r.close();
                        r = open(model);
                        base = fed;
                    }
                }
            } finally {
                r.close();
                if (free != null) free.close();
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable e) {
            Log.add("Escuta local falhou: " + e.getMessage());
        }
    }

    private static Recognizer open(Model m) throws java.io.IOException {
        Recognizer r = new Recognizer(m, RATE, GRAMMAR);
        r.setWords(true);
        return r;
    }

    /** What the whole language makes of the sound between two moments, best guesses first. */
    private JSONArray freely(Model m, long from, long to) throws Exception {
        long at = fed;
        for (short[] b : last) at -= b.length;
        short[] cut = new short[(int) Math.max(0, Math.min(to, fed) - Math.max(from, at)) + 11200];
        int n = 3200;                                        // quiet around it, so that it is taken as a whole
        for (short[] b : last) for (short v : b) { if (at >= from && at < to && n < cut.length - 8000) cut[n++] = v; at++; }
        if (free == null) { free = new Recognizer(m, RATE); free.setMaxAlternatives(3); }     // opening it takes as long as using it
        else free.reset();
        JSONArray all = new JSONArray();
        if (free.acceptWaveForm(cut, cut.length)) add(all, free.getResult());
        add(all, free.getFinalResult());
        return all;
    }

    private static void add(JSONArray to, String result) throws org.json.JSONException {
        JSONArray a = new JSONObject(result).optJSONArray("alternatives");
        for (int i = 0; a != null && i < a.length(); i++) to.put(a.getJSONObject(i).optString("text").trim());
    }

    /** "Winee" comes out as we knew, when you, why me...: two to four words that begin like it and end like the command. */
    static boolean sounds(String text, boolean on) {
        return text.matches(on ? "(why|whiny|while|windy|y|we|when)( \\S+){0,2} (on|own|one|home|neon|leone?)|(we|when|for) (you|knew|know)"
                : "(why|whiny|while|windy|y|we|we've|when)( \\S+){0,2} (off|of)");
    }

    private boolean sure(Model m, boolean on, double from, double to, long base) throws Exception {
        long began = System.currentTimeMillis();
        JSONArray t = freely(m, base + (long) ((from - 0.35) * RATE), base + (long) ((to + 0.35) * RATE));
        boolean yes = false;
        for (int i = 0; i < t.length(); i++) yes |= sounds(t.optString(i), on);
        android.util.Log.i("Winee", "Winee " + (on ? "On" : "Off") + (yes ? " confirmado" : " descartado") + " em " + (System.currentTimeMillis() - began) + " ms: " + t);
        return yes;
    }

    private void judge(Model model, JSONArray words, long base) throws Exception {
        if (words == null) return;
        JSONObject name = null, next = null;
        int others = 0, at = 0;
        for (int i = 0; i < words.length(); i++) {
            JSONObject w = words.optJSONObject(i);
            String s = w.optString("word");
            if (s.equals("winnie") || s.equals("weenie")) {
                if (name == null) { name = w; at = i; next = words.optJSONObject(i + 1); }
            } else if (!s.equals("on") && !s.equals("off")
                    && w.optDouble("end") - w.optDouble("start") > 0.3) others++;
        }
        if (name == null) return;
        double conf = name.optDouble("conf");
        String after = next == null ? "" : next.optString("word");
        if (others == 0 && (after.equals("on") || after.equals("off"))) {
            if (conf >= 0.45 && next.optDouble("conf") >= COMMAND_CONF) {
                if (sure(model, after.equals("on"), name.optDouble("start"), words.optJSONObject(words.length() - 1).optDouble("end"), base))
                    listener.onCommand(after.equals("on"));
                return;
            }
        }
        // Called by name at the start ("Winee...", "Oi Winee..."); deeper in a sentence it has to be clearer.
        if (conf >= (at <= 1 ? NAME_CONF : INSIDE_CONF)) {
            JSONObject first = words.optJSONObject(0);
            listener.onName(base + (long) (Math.max(0, first.optDouble("start") - 0.3) * RATE));
        }
    }
}
