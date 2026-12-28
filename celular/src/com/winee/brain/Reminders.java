package com.winee.brain;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reminders and timers. Kept on the phone and woken by Android's alarm clock, so
 * they go off without the PC, without internet and with the microphone off.
 */
public class Reminders extends BroadcastReceiver {
    private static final String KEY = "lembretes", CHANNEL = "lembretes";
    private static final Locale BR = new Locale("pt", "BR");
    private static final int MOST = 50;

    @Override public void onReceive(Context c, Intent i) {
        for (JSONObject r : due(c, System.currentTimeMillis())) announce(c, r);
        arm(c);
    }

    // ── what the assistant asks for ─────────────────────────────────────────

    static synchronized String run(Context c, JSONObject a) throws JSONException {
        switch (a.optString("action", "criar")) {
            case "listar": return list(c);
            case "apagar": return remove(c, a.optString("id").trim(), a.optString("text"));
            case "criar": return add(c, a);
            default: return "failed: action é criar, listar ou apagar";
        }
    }

    private static String add(Context c, JSONObject a) throws JSONException {
        long now = System.currentTimeMillis(), at;
        String text = a.optString("text").trim().replaceAll("\\s+", " "), repeat = a.optString("repeat").trim();
        String seconds = a.optString("in_seconds").trim(), when = a.optString("when").trim();
        boolean timer = !seconds.isEmpty();
        if (!repeat.matches("|diario|dias_uteis|semanal")) return "failed: repeat é diario, dias_uteis ou semanal";
        if (timer) {
            double s;
            try { s = Double.parseDouble(seconds); } catch (NumberFormatException e) { return "failed: in_seconds é um número"; }
            if (!(s >= 1 && s <= 366 * 86400.0)) return "failed: tempo fora do limite";
            at = now + (long) (s * 1000);
        } else {
            at = parse(when, now);
            if (at < 0) return "failed: when é AAAA-MM-DD HH:MM";
            if (at <= now) return "failed: esse horário já passou; agora são " + when(now);
            if (text.isEmpty()) return "failed: faltou dizer o que lembrar";
        }
        JSONArray all = all(c);
        if (all.length() >= MOST) return "failed: já há " + MOST + " lembretes; apague algum";
        int id = 1;
        for (int i = 0; i < all.length(); i++) id = Math.max(id, all.getJSONObject(i).getInt("id") + 1);
        if (text.length() > 200) text = text.substring(0, 200);
        all.put(new JSONObject().put("id", id).put("at", at).put("text", text).put("repeat", repeat)
                .put("length", timer ? Math.round((at - now) / 1000.0) : 0));
        save(c, all);
        arm(c);
        return "ok: marcado para " + when(at) + (timer ? ", daqui a " + span((at - now) / 1000) : "")
                + (repeat.isEmpty() ? "" : ", repete: " + repeat) + " (id " + id + ")";
    }

    private static String list(Context c) throws JSONException {
        List<JSONObject> all = sorted(c);
        if (all.isEmpty()) return "ok: nenhum lembrete nem timer marcado";
        long now = System.currentTimeMillis();
        StringBuilder b = new StringBuilder("ok:");
        for (JSONObject r : all)
            b.append("\nid ").append(r.getInt("id")).append(": ").append(name(r)).append(", ").append(when(r.getLong("at")))
                    .append(", faltam ").append(span(Math.max(0, r.getLong("at") - now) / 1000))
                    .append(r.optString("repeat").isEmpty() ? "" : ", repete: " + r.optString("repeat"));
        return b.toString();
    }

    private static String remove(Context c, String id, String text) throws JSONException {
        JSONArray all = all(c), left = new JSONArray();
        String want = Store.fold(text).trim();
        List<String> gone = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject r = all.getJSONObject(i);
            boolean hit = id.equals("todos") || (!id.isEmpty() ? id.equals(r.optString("id"))
                    : !want.isEmpty() && Store.fold(name(r)).contains(want));
            if (hit) gone.add(name(r)); else left.put(r);
        }
        if (gone.isEmpty()) return "failed: não achei esse lembrete; use listar para ver os ids";
        if (gone.size() > 1 && !id.equals("todos"))
            return "failed: mais de um combina (" + String.join("; ", gone) + "); use o id";
        save(c, left);
        arm(c);
        return "ok: apagado: " + String.join("; ", gone);
    }

    // ── the clock ───────────────────────────────────────────────────────────

    /** One alarm, for the earliest. A time that went by while the phone was off goes off at once. */
    static synchronized void arm(Context c) {
        try {
            AlarmManager m = c.getSystemService(AlarmManager.class);
            PendingIntent p = PendingIntent.getBroadcast(c, 4, new Intent(c, Reminders.class),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            List<JSONObject> all = sorted(c);
            if (all.isEmpty()) { m.cancel(p); return; }
            m.setAlarmClock(new AlarmManager.AlarmClockInfo(all.get(0).getLong("at"), PendingIntent.getActivity(c, 4,
                    new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)), p);
        } catch (Exception e) { Log.add("Lembretes: " + e.getMessage()); }
    }

    /** Takes out the ones whose time has come, and puts the repeating ones at their next time. */
    static synchronized List<JSONObject> due(Context c, long now) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray all = all(c), left = new JSONArray();
            for (int i = 0; i < all.length(); i++) {
                JSONObject r = all.getJSONObject(i);
                if (r.getLong("at") > now + 500) { left.put(r); continue; }
                out.add(new JSONObject(r.toString()));
                if (!r.optString("repeat").isEmpty()) left.put(r.put("at", next(r.getLong("at"), r.getString("repeat"), now)));
            }
            if (!out.isEmpty()) save(c, left);
        } catch (JSONException e) { Log.add("Lembretes: " + e.getMessage()); }
        return out;
    }

    static long next(long at, String repeat, long now) {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(at);
        do {
            k.add(Calendar.DAY_OF_MONTH, repeat.equals("semanal") ? 7 : 1);
        } while (k.getTimeInMillis() <= now || repeat.equals("dias_uteis")
                && (k.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || k.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY));
        return k.getTimeInMillis();
    }

    /** The notification always; the voice when she is up, and she comes back up when she is not. */
    private static void announce(Context c, JSONObject r) {
        boolean timer = r.optLong("length") > 0;
        boolean late = System.currentTimeMillis() - r.optLong("at") > 10 * 60_000;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Lembretes e timers", NotificationManager.IMPORTANCE_HIGH));
        nm.notify(100 + r.optInt("id"), new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(timer ? "O tempo acabou" : "Lembrete").setContentText(name(r)).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM).setWhen(r.optLong("at")).setShowWhen(true)
                .setContentIntent(PendingIntent.getActivity(c, 4, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE)).build());
        Log.add((timer ? "Timer: " : "Lembrete: ") + name(r));
        String say = (timer ? r.optString("text").isEmpty() ? "O tempo acabou: " + name(r) : "O tempo acabou: " + r.optString("text")
                : "Lembrete: " + name(r)) + (late ? ". Era para as " + when(r.optLong("at")) : "") + ".";
        BrainService b = BrainService.current;
        if (b != null) b.remind(say); else Alive.schedule(c, 3000);
    }

    // ── small pieces ────────────────────────────────────────────────────────

    private static JSONArray all(Context c) {
        try { return new JSONArray(Store.get(c).prefs.getString(KEY, "[]")); }
        catch (JSONException e) { return new JSONArray(); }
    }

    private static void save(Context c, JSONArray all) {
        Store.get(c).prefs.edit().putString(KEY, all.toString()).commit();
        Runnable r = BrainService.onState;
        if (r != null) r.run();
    }

    private static List<JSONObject> sorted(Context c) {
        JSONArray all = all(c);
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) out.add(all.optJSONObject(i));
        out.sort((x, y) -> Long.compare(x.optLong("at"), y.optLong("at")));
        return out;
    }

    /** For the screen: the next one, or nothing. */
    static synchronized String next(Context c) {
        List<JSONObject> all = sorted(c);
        return all.isEmpty() ? "" : "Próximo: " + when(all.get(0).optLong("at")) + ", " + name(all.get(0))
                + (all.size() > 1 ? " (+" + (all.size() - 1) + ")" : "");
    }

    private static String name(JSONObject r) {
        String t = r.optString("text");
        return !t.isEmpty() ? t : "timer de " + span(r.optLong("length"));
    }

    /** "2026-12-28 20:00", or only "20:00": the next time the clock shows it. -1 when it is neither. */
    static long parse(String s, long now) {
        s = s.replace('T', ' ');
        boolean clock = s.matches("\\d{1,2}:\\d{2}");
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        f.setLenient(false);
        try {
            if (!clock) return f.parse(s).getTime();
            Calendar k = Calendar.getInstance();
            k.setTime(f.parse(new SimpleDateFormat("yyyy-MM-dd ", Locale.US).format(new Date(now)) + s));
            if (k.getTimeInMillis() <= now) k.add(Calendar.DAY_OF_MONTH, 1);
            return k.getTimeInMillis();
        } catch (ParseException e) { return -1; }
    }

    private static String when(long at) { return new SimpleDateFormat("EEE dd/MM HH:mm", BR).format(new Date(at)); }

    static String span(long s) {
        long d = s / 86400, h = s % 86400 / 3600, m = s % 3600 / 60;
        s %= 60;
        List<String> p = new ArrayList<>();
        if (d > 0) p.add(d + (d == 1 ? " dia" : " dias"));
        if (h > 0) p.add(h + (h == 1 ? " hora" : " horas"));
        if (m > 0) p.add(m + (m == 1 ? " minuto" : " minutos"));
        if (s > 0 && d == 0 && h == 0 || p.isEmpty()) p.add(s + (s == 1 ? " segundo" : " segundos"));
        return String.join(" e ", p);
    }
}
