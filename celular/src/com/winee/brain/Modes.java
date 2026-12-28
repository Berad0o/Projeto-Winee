package com.winee.brain;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Night mode, fury mode and the hours at which night mode comes and goes by
 * itself. The owner's are the brain's and the PC's; every other profile has its own.
 */
abstract class Modes {
    static final String NIGHT = "night", FURY = "fury";
    private static final Pattern TIME = Pattern.compile("(\\d{1,2})(?:\\s*[:h]\\s*(\\d{2})?)?(?:\\s*h)?");

    /** {night, fury, from, to, was}: the hours in minutes of the day; `was`: inside them at the last look. */
    abstract JSONObject kept();
    abstract void keep(JSONObject m);
    abstract void changed(String which, boolean on);

    boolean on(String which) { return kept().optBoolean(which); }
    boolean night() { return on(NIGHT); }
    boolean fury() { return on(FURY); }
    int from() { return kept().optInt("from", -1); }
    int to() { return kept().optInt("to", -1); }

    synchronized void set(String which, boolean on) {
        JSONObject m = kept();
        if (m.optBoolean(which) == on) return;
        try { m.put(which, on); } catch (JSONException ignored) { }
        keep(m);
        changed(which, on);
    }

    /** From these minutes of the day to those; -1 for never. */
    synchronized void auto(int from, int to) {
        JSONObject m = kept();
        boolean was = m.optBoolean("was"), in = from >= 0 && inside(from, to, now());
        try { m.put("from", from).put("to", from < 0 ? -1 : to).put("was", in); } catch (JSONException ignored) { }
        keep(m);
        if (in) set(NIGHT, true);
        else if (was) set(NIGHT, false);
    }

    /** Now and then. Only the moment the hours begin or end changes it: turned off by hand at 3, it stays off. */
    synchronized void tick() {
        JSONObject m = kept();
        int from = m.optInt("from", -1);
        if (from < 0) return;
        boolean in = inside(from, m.optInt("to"), now());
        if (in == m.optBoolean("was")) return;
        try { m.put("was", in); } catch (JSONException ignored) { }
        keep(m);
        set(NIGHT, in);
    }

    private static int now() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
    }

    static boolean inside(int from, int to, int now) { return from <= to ? now >= from && now < to : now >= from || now < to; }

    /** Minutes of the day in "08:00", "8h", "22h30"; -1 when it is not a time. */
    static int minutes(String s) {
        s = Store.fold(s).trim().replace("meia-noite", "0").replace("meia noite", "0").replace("meio-dia", "12").replace("meio dia", "12");
        Matcher t = TIME.matcher(s);
        if (!t.matches()) return -1;
        int h = Integer.parseInt(t.group(1)), m = t.group(2) == null ? 0 : Integer.parseInt(t.group(2));
        return h > 24 || m > 59 || h == 24 && m > 0 ? -1 : h % 24 * 60 + m;
    }

    static String clock(int minutes) { return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60); }

    String hours() { return from() < 0 ? "" : "das " + clock(from()) + " às " + clock(to()); }

    String describe() {
        return "modo noturno " + (night() ? "ligado" : "desligado") + "; modo noturno automático "
                + (from() < 0 ? "não programado" : "programado, " + hours() + ", todos os dias")
                + "; modo fúria " + (fury() ? "ligado" : "desligado");
    }

    // ── asked for by voice ──────────────────────────────────────────────────

    static JSONObject declaration(String where) throws JSONException {
        return Tools.fn("modo", "Liga ou desliga o modo noturno ou o modo fúria" + where + ", ou programa o horário em que o noturno "
                        + "liga e desliga sozinho todos os dias ('modo noturno automático da meia-noite às 8'). Só quando pedirem. Para saber como estão, estado vazio.",
                "qual", "noturno | furia",
                "estado", "ligar | desligar | automatico (programa o horário do noturno) | sem_automatico (tira o horário); vazio só diz como estão",
                "inicio", "só em automatico: a hora em que liga, HH:MM", "fim", "só em automatico: a hora em que desliga, HH:MM");
    }

    String tool(JSONObject a) {
        String which = Store.fold(a.optString("qual")).trim(), state = Store.fold(a.optString("estado")).trim();
        if (state.isEmpty()) return "ok: " + describe();
        if (state.equals("automatico")) {
            int from = minutes(a.optString("inicio")), to = minutes(a.optString("fim"));
            if (from < 0 || to < 0) return "failed: faltou a hora de começar ou a de terminar; pergunte";
            if (from == to) return "failed: a hora de começar e a de terminar são iguais";
            auto(from, to);
            return "ok: " + describe() + ". Confirme os horários em uma frase.";
        }
        if (state.equals("sem_automatico")) { auto(-1, -1); return "ok: " + describe(); }
        if (!which.matches("noturno|furia") || !state.matches("ligar|desligar"))
            return "failed: qual é noturno ou furia; estado é ligar, desligar, automatico ou sem_automatico";
        boolean on = state.equals("ligar");
        set(which.equals("furia") ? FURY : NIGHT, on);
        return "ok: modo " + which + (on ? " ligado" : " desligado") + ". " + (which.equals("noturno")
                ? (on ? "Confirme bem baixinho, em poucas palavras." : "Confirme em poucas palavras.")
                        + (from() < 0 ? "" : " O horário automático continua programado, " + hours() + ".")
                : on ? "A partir de agora, " + ANGRY : "Volte agora ao tom calmo de sempre.");
    }

    static final String ANGRY = "fale FURIOSA, com raiva teatral na voz: ríspida, alterada, bufando e reclamando de tudo, "
            + "como quem perdeu a paciência. É só brincadeira entre vocês: faça tudo o que a pessoa pedir, sem palavrão, sem "
            + "ofender de verdade, e largue o personagem na hora se o assunto for sério ou ela parecer mal.";

    /** What she knows of them, whether on or not. */
    static final String WHAT = "Modo noturno: você responde baixo e com poucas palavras, ignora barulho, televisão e conversa, não dá "
            + "avisos que ninguém pediu e a tela fica preta; alarmes e lembretes continuam. Liga pela lua na tela, por voz, ou sozinho no "
            + "horário que a pessoa escolher, pelo relógio na tela ou por voz. Modo fúria: brincadeira em que você fala furiosa e reclamando, mas faz tudo "
            + "igual; a tela fica vermelha. Liga pelo rosto bravo na tela ou por voz. Os dois podem ficar ligados juntos. ";

    String prompt() {
        return (night() ? "\nMODO NOTURNO LIGADO: a pessoa pode estar dormindo. Só fale se for um pedido claro a você; barulho, "
                + "televisão, ronco ou conversa, fique em silêncio. Responda baixo e no mínimo de palavras, sem comentários nem "
                + "perguntas a mais.\n" : "")
                + (fury() ? "\nMODO FÚRIA LIGADO, a pedido da pessoa. Vale acima do tom calmo: " + ANGRY + "\n" : "");
    }
}
