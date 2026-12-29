package com.winee.brain;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Recognizer;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.function.Consumer;

/**
 * "Winee Ative" and "Winee Desative", said to a guest's phone: other words than this
 * phone's "Winee On", so that one never switches the other. Recognised here, and with the
 * microphone off there nothing it hears goes any further than this class. The English
 * model hears the name and the Portuguese one the command; only both together count, and
 * only when nothing else was said, so that "Winee, desative o alarme" stays a request.
 */
final class Switch {
    private static final String NAME = "[\"winnie\",\"weenie\",\"[unk]\"]", COMMAND = "[\"ative\",\"desative\",\"alarme\",\"modo\","
            + "\"noturno\",\"som\",\"lembrete\",\"microfone\",\"por favor\",\"não\",\"está\",\"isso\",\"ainda\",\"[unk]\"]";

    private static final class Sound {
        final short[] pcm; final boolean muted;
        Sound(short[] pcm, boolean muted) { this.pcm = pcm; this.muted = muted; }
    }

    private final BlockingQueue<Sound> queue = new ArrayBlockingQueue<>(150);
    private final Thread thread;

    Switch(String english, String portuguese, Consumer<Boolean> said) {
        thread = new Thread(() -> loop(english, portuguese, said), "Switch");
        thread.start();
    }

    void close() { thread.interrupt(); }

    /** muted: that microphone is off, and only "ative" means something; on, only "desative". */
    void hear(short[] pcm, boolean muted) { queue.offer(new Sound(pcm, muted)); }

    private void loop(String english, String portuguese, Consumer<Boolean> said) {
        try (Recognizer name = new Recognizer(StopWord.model(english), 16000, NAME);
             Recognizer command = new Recognizer(StopWord.model(portuguese), 16000, COMMAND)) {
            name.setWords(true);
            command.setWords(true);
            while (true) {
                Sound s = queue.take();
                name.acceptWaveForm(s.pcm, s.pcm.length);
                if (!command.acceptWaveForm(s.pcm, s.pcm.length)) continue;
                JSONArray c = new JSONObject(command.getResult()).optJSONArray("result");
                Boolean on = judge(new JSONObject(name.getFinalResult()).optJSONArray("result"), c);
                if (on != null && on == s.muted) said.accept(on);
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable e) { Log.add("“Winee Ative” não está disponível: " + e.getMessage()); }
    }

    private static double length(JSONObject w) { return w.optDouble("end") - w.optDouble("start"); }

    static Boolean judge(JSONArray name, JSONArray command) {
        if (name == null || command == null) return null;
        int i = 0, k = command.length() - 1;
        while (i < name.length() && name.optJSONObject(i).optString("word").equals("[unk]") && length(name.optJSONObject(i)) <= 0.25) i++;
        while (k >= 0 && command.optJSONObject(k).optString("word").equals("[unk]") && length(command.optJSONObject(k)) <= 0.12) k--;
        if (i == name.length() || k < 0) return null;
        JSONObject n = name.optJSONObject(i), c = command.optJSONObject(k), last = name.optJSONObject(name.length() - 1);
        if (!n.optString("word").matches("winnie|weenie") || n.optDouble("conf") < 0.45 || last.optDouble("end") - n.optDouble("end") > 1.25) return null;
        if (!c.optString("word").matches("(des)?ative") || c.optDouble("conf") < 0.9 || c.optDouble("start") < n.optDouble("start") + 0.1) return null;
        return c.optString("word").equals("ative");
    }
}
