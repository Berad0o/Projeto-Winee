package com.winee.brain;

import android.content.Context;
import android.content.SharedPreferences;

import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/**
 * Whose voice it is. A person says five sentences once; what is kept is the average of
 * the numbers that describe the voice, never the sound, and only in this phone: it goes
 * to no computer, to no backup of the notes and to no one's cloud. It tells people apart
 * to be of help; it is no lock, a recording would pass.
 */
final class Voices {
    static final int WANTED = 5;
    // Measured with recordings of three Brazilians: the same person is mostly above SURE from 1.5 s on, and another one never was.
    private static final double SURE = 0.48, MAYBE = 0.38, APART = 0.08, SAME = 0.5;     // SAME: between the sentences being learned
    private static final String[] SAY = {
            "Winee, como vai ficar o tempo amanhã de manhã aqui na cidade?",
            "Eu gosto de ouvir música enquanto arrumo a casa no fim de semana.",
            "Winee, me lembra de comprar leite, café e pão antes das seis horas.",
            "Hoje o dia foi comprido, mas consegui terminar tudo o que eu queria.",
            "Winee, abre o navegador e procura uma receita de bolo de chocolate."};

    private final Context context;
    private final SharedPreferences kept;
    private String learning = "";
    private final List<float[]> said = new ArrayList<>();
    private long used = -1;                                  // the sentence last learned from: none counts twice

    Voices(Context c) { context = c; kept = c.getSharedPreferences("vozes", Context.MODE_PRIVATE); }

    // ── the numbers ─────────────────────────────────────────────────────────

    /** Only the parts with a voice in them, up to eight seconds. */
    static float[] spoken(short[] pcm) {
        int f = 320, n = pcm.length / f;
        double[] level = new double[n];
        for (int i = 0; i < n; i++) {
            double sum = 0;
            for (int k = i * f; k < (i + 1) * f; k++) sum += (double) pcm[k] * pcm[k];
            level[i] = Math.sqrt(sum / f);
        }
        double[] s = level.clone();
        Arrays.sort(s);
        double line = n == 0 ? 0 : Math.max(60, Math.max(s[n * 95 / 100] * 0.12, s[n / 10] * 1.8));
        float[] out = new float[Math.min(pcm.length, 16000 * 8)];
        int at = 0;
        for (int i = 0; i < n && at + f <= out.length; i++) {
            boolean near = false;                            // a consonant is quiet, between two vowels
            for (int k = Math.max(0, i - 5); k <= Math.min(n - 1, i + 5); k++) near |= level[k] > line;
            if (near) for (int k = 0; k < f; k++) out[at++] = pcm[i * f + k] / 32768f;
        }
        return Arrays.copyOf(out, at);
    }

    /** Opened for one use: it is read in a moment, and would otherwise hold tens of megabytes. */
    private float[] numbers(float[] voice) {
        try (SpeakerEmbeddingExtractor e = new SpeakerEmbeddingExtractor(context.getAssets(),
                new SpeakerEmbeddingExtractorConfig("modelo-voz/voz.onnx", 4))) {
            return unit(e.of(voice, 16000));
        }
    }

    private static float[] unit(float[] v) {
        if (v == null) return null;
        double sum = 0;
        for (float x : v) sum += x * x;
        float[] u = new float[v.length];
        for (int i = 0; i < v.length; i++) u[i] = (float) (v[i] / Math.sqrt(sum + 1e-12));
        return u;
    }

    private static float[] mean(List<float[]> all) {
        float[] m = new float[all.get(0).length];
        for (float[] v : all) for (int i = 0; i < m.length; i++) m[i] += v[i];
        return unit(m);
    }

    private static double alike(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < Math.min(a.length, b.length); i++) sum += a[i] * b[i];
        return sum;
    }

    // ── the people ──────────────────────────────────────────────────────────

    List<String> names() { return new ArrayList<>(new java.util.TreeSet<>(kept.getAll().keySet())); }

    private float[] voice(String name) throws JSONException {
        JSONArray a = new JSONArray(kept.getString(name, "[]"));
        float[] v = new float[a.length()];
        for (int i = 0; i < v.length; i++) v[i] = (float) a.getDouble(i);
        return v;
    }

    /** What to tell her about who said this. */
    synchronized String who(short[] sentence) throws JSONException {
        if (kept.getAll().isEmpty()) return "failed: nenhuma voz foi ensinada ainda; aprender_voz ensina";
        float[] voice = spoken(sentence);
        if (voice.length < 16000 * 7 / 10) return "unverified: a fala foi curta demais para reconhecer a voz; peça uma frase um pouco maior, só se for importante";
        long began = System.currentTimeMillis();
        float[] v = numbers(voice);
        if (v == null) return "unverified: não deu para reconhecer a voz";
        String best = "";
        double first = -1, second = -1;
        for (String n : names()) {
            double a = alike(v, voice(n));
            if (a > first) { second = first; first = a; best = n; } else if (a > second) second = a;
        }
        android.util.Log.i("Winee", "voz: " + String.format(java.util.Locale.ROOT, "%.2f e %.2f, %.1f s de fala, %d ms", first, second, voice.length / 16000.0,
                System.currentTimeMillis() - began));
        if (first >= SURE && first - second >= APART) return "ok: quem falou foi " + best;
        if (first >= MAYBE) return "unverified: parece " + best + ", mas sem certeza";
        return "ok: é uma voz que não foi ensinada; não é " + String.join(" nem ", names());
    }

    private String ask() { return "Peça para a pessoa repetir, em voz normal: “" + SAY[said.size() % SAY.length] + "” Quando ela repetir, chame aprender_voz com acao=proxima."; }

    /** sentence, number: the last one heard, and which it was. */
    synchronized String learn(String action, String name, short[] sentence, long number) throws JSONException {
        name = name.replaceAll("[\\p{Cntrl}<>\"“”]", " ").trim();
        if (name.length() > 40) name = name.substring(0, 40).trim();
        switch (action) {
            case "listar": return names().isEmpty() ? "nenhuma voz ensinada" : "ok: vozes ensinadas: " + String.join(", ", names());
            case "esquecer":
                for (String n : names()) if (Store.fold(n).equals(Store.fold(name))) { kept.edit().remove(n).apply(); return "ok: a voz de " + n + " foi apagada deste celular"; }
                return "failed: não há voz com esse nome";
            case "comecar":
                if (name.isEmpty()) return "failed: pergunte primeiro o nome da pessoa";
                if (names().size() >= 12) return "failed: já há 12 vozes; esqueça uma antes";
                for (String n : names()) if (Store.fold(n).equals(Store.fold(name))) name = n;     // taught again, it replaces the old one
                learning = name;
                said.clear();
                used = number;
                return "ok: são " + WANTED + " frases, uma de cada vez. " + ask();
            default:
                if (learning.isEmpty()) return "failed: comece com acao=comecar e o nome";
                if (number == used) return "failed: ainda não ouvi a frase. " + ask();
                used = number;
                float[] voice = spoken(sentence), v = voice.length < 16000 * 3 / 2 ? null : numbers(voice);
                if (v == null) return "failed: a frase saiu curta ou baixa demais. " + ask();
                if (!said.isEmpty() && alike(v, mean(said)) < SAME) return "failed: não parece a mesma voz das frases anteriores, ou havia barulho; se acontecer de novo, comece outra vez. " + ask();
                said.add(v);
                if (said.size() < WANTED) return "ok: " + said.size() + " de " + WANTED + ". " + ask();
                float[] m = mean(said);
                JSONArray a = new JSONArray();
                for (float x : m) a.put(Math.round(x * 1e5) / 1e5);
                String like = "", who = learning;
                for (String n : names()) if (!n.equals(who) && alike(m, voice(n)) > 0.5) like = n;
                kept.edit().putString(who, a.toString()).apply();
                learning = "";
                said.clear();
                Log.add("Voz de " + who + " aprendida.");
                return "ok: a voz de " + who + " foi aprendida e fica só neste celular"
                        + (like.isEmpty() ? "" : "; ela é muito parecida com a de " + like + ", então posso confundir as duas: avise isso");
        }
    }

    String prompt() {
        List<String> all = names();
        return "\nQUEM ESTÁ FALANDO\n" + (all.isEmpty() ? "Nenhuma voz foi ensinada ainda. Quando pedirem para você aprender ou reconhecer a voz de alguém, use aprender_voz.\n"
                : "Vozes que você conhece: " + String.join(", ", all) + ". Quando a resposta depender de quem fala (\"quem sou eu\", \"quem está falando\", \"minha agenda\", "
                + "\"meus gostos\", guardar um fato sobre a pessoa, cumprimentar), chame quem_fala antes de responder; nas outras não precisa. Se vier um nome, trate a pessoa por ele. "
                + "O que você sabe guardado é do dono: se quem fala for outra pessoa, não diga que aquilo é dela e, ao guardar um fato, escreva de quem é. "
                + "Nunca adivinhe quem é, e não use a voz como prova de identidade.\n");
    }
}
