package com.winee.brain;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Iterator;
import java.util.Locale;
import java.util.TimeZone;

/**
 * How much of the day's use went, and to whom. Gemini tells what each answer cost
 * but never how much is left, so 100% is a figure kept here: a starting guess,
 * put where Gemini refuses for quota, and moved up on a day that goes past it. The
 * owner is only counted; everyone else together may use SHARE percent. At 100, as the
 * owner asked on 2026-12-30, nobody is stopped here: only Gemini says no.
 */
final class Usage {
    static final String OWNER = "adm";
    static final int SHARE = 100;
    private static final long DAILY = 4_000_000, LEAST = 1_000_000;
    private static final TimeZone ZONE = TimeZone.getTimeZone("America/Los_Angeles");     // where Gemini's day turns

    private final SharedPreferences prefs;

    Usage(SharedPreferences prefs) { this.prefs = prefs; }

    private JSONObject day() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(ZONE);
        String today = f.format(new Date());
        try {
            JSONObject d = new JSONObject(prefs.getString("day", "{}"));
            if (today.equals(d.optString("day"))) return d;
            return new JSONObject().put("day", today).put("by", new JSONObject());
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private long budget() { return prefs.getLong("budget", DAILY); }

    /** who: a profile's id, or "" for someone who has none yet. */
    synchronized void add(String who, long tokens) {
        if (tokens <= 0 || tokens > 5_000_000) return;
        try {
            JSONObject d = day(), by = d.getJSONObject("by");
            by.put(who, by.optLong(who) + tokens);
            prefs.edit().putString("day", d.toString()).apply();
            long all = used(true) + used(false);
            if (all > budget()) prefs.edit().putLong("budget", all + all / 4).apply();       // it was more than we thought
        } catch (JSONException ignored) { }
    }

    private long used(boolean owner) {
        JSONObject by = day().optJSONObject("by");
        long n = 0;
        for (Iterator<String> i = by.keys(); i.hasNext(); ) { String k = i.next(); if (owner == k.equals(OWNER)) n += by.optLong(k); }
        return n;
    }

    /** Gemini said the quota is gone. Too early in the count it is some other limit, of the minute perhaps. */
    synchronized void refused() {
        long all = used(true) + used(false);
        if (all >= LEAST) prefs.edit().putLong("budget", all).apply();
        Log.add("O Gemini recusou por limite, com " + all / 1000 + " mil tokens usados hoje" + (all >= LEAST ? "; anotei como o limite do dia." : "; parece ser o limite por minuto."));
    }

    private static int percent(long part, long whole) { return part <= 0 ? 0 : (int) Math.max(1, Math.min(100, part * 100 / whole)); }

    synchronized int total() { return percent(used(true) + used(false), budget()); }

    /** Of the part everyone else shares. When the owner has used much of the day, what is left is less than that part. */
    synchronized int guests() {
        long theirs = used(false), most = Math.min(budget() * SHARE / 100, budget() - used(true));
        return most <= 0 ? 100 : percent(theirs, most);
    }

    boolean guestsMay() { return SHARE >= 100 || guests() < 100; }

    String renews() {
        Calendar c = Calendar.getInstance(ZONE);
        c.add(Calendar.DAY_OF_YEAR, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        return new SimpleDateFormat("HH:mm", Locale.ROOT).format(c.getTime());
    }

    // ── for the screens (Panels.usage) ──────────────────────────────────────

    synchronized JSONObject forOwner(Profiles profiles) {
        long all = budget();
        try {
            JSONArray rows = new JSONArray().put(row("Você, o administrador", percent(used(true), all), "sem limite"))
                    .put(row("Todas as outras pessoas", percent(used(false), all), SHARE >= 100 ? "sem limite, por enquanto" : "podem usar até " + SHARE + "%, juntas"));
            JSONObject by = day().getJSONObject("by");
            for (Iterator<String> i = by.keys(); i.hasNext(); ) {
                String k = i.next();
                if (k.equals(OWNER)) continue;
                String name = profiles.name(k);
                rows.put(row(k.isEmpty() ? "Sem perfil" : name.isEmpty() ? "Perfil apagado" : name, percent(by.optLong(k), all), ""));
            }
            return new JSONObject().put("pct", total()).put("title", "do uso de hoje").put("rows", rows)
                    .put("foot", "Zera todo dia às " + renews() + ". É uma estimativa: o Gemini informa quanto cada conversa "
                            + "gastou, mas não quanto ainda falta. Se ele recusar antes, eu corrijo a conta sozinha.");
        } catch (JSONException e) { return new JSONObject(); }
    }

    synchronized JSONObject forGuest(String who) {
        long most = Math.max(1, Math.min(budget() * SHARE / 100, budget() - used(true)));
        long mine = day().optJSONObject("by").optLong(who);
        try {
            return new JSONObject().put("pct", guests()).put("title", "do limite de hoje").put("rows", new JSONArray()
                    .put(row("Você", percent(mine, most), "")).put(row("Outras pessoas", percent(used(false) - mine, most), "")))
                    .put("foot", "O limite é do Gemini, dividido entre todas as pessoas que usam esta Winee, e aqui é só uma estimativa: ela conversa até ele "
                            + "recusar. Zera às " + renews() + ".");
        } catch (JSONException e) { return new JSONObject(); }
    }

    private static JSONObject row(String name, int pct, String note) throws JSONException {
        return new JSONObject().put("name", name).put("pct", pct).put("note", note);
    }

    synchronized String describe() {
        return "uso de hoje, estimado: " + total() + "% no total; administrador " + percent(used(true), budget())
                + "%, sem limite; outras pessoas " + percent(used(false), budget()) + "%, " + (SHARE >= 100 ? "sem limite por enquanto" : "de no máximo " + SHARE + "% somadas") + "; só o Gemini pode recusar; zera às " + renews();
    }
}
