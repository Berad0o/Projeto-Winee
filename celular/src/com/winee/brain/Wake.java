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
            long base = 0, fed = 0;
            Recognizer r = open(model);
            try {
                while (running) {
                    short[] b = queue.take();
                    boolean end = r.acceptWaveForm(b, b.length);
                    fed += b.length;
                    if (!end) continue;
                    judge(new JSONObject(r.getResult()).optJSONArray("result"), base);
                    if (fed - base > RATE * 600L) {       // its clock is a float: start over
                        r.close();
                        r = open(model);
                        base = fed;
                    }
                }
            } finally {
                r.close();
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

    private void judge(JSONArray words, long base) {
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
