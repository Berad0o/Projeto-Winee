package com.winee.brain;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract.Instances;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The user's day: the weather (Open-Meteo), the phone's own calendar, only read, and the spoken lists. */
final class Day {
    private static final Locale BR = new Locale("pt", "BR");
    /** The calendar was asked for and is not allowed yet: the screen shows Android's question (MainActivity). */
    static volatile boolean askCalendar;

    // ── weather ─────────────────────────────────────────────────────────────

    /** `city` empty: where the user lives, from the memory both sides share. */
    static String weather(Store store, String city, boolean lives) throws Exception {
        city = city.trim();
        String home = home(store);
        if (city.isEmpty()) city = home;
        if (city.isEmpty()) return "failed: ainda não sei a cidade; pergunte em que cidade ele mora e chame de novo com mora_la=sim";
        String said = forecast(store, city);
        if (lives && !city.equals(home) && said.startsWith("ok")) store.remember("identity", "city", city);
        return said;
    }

    static String forecast(Store store, String city) throws Exception {
        JSONObject at = place(store, city);
        if (at == null) return "failed: não achei a cidade " + city;
        JSONObject f = get("https://api.open-meteo.com/v1/forecast?latitude=" + at.getDouble("lat") + "&longitude="
                + at.getDouble("lon") + "&current=temperature_2m,apparent_temperature,weather_code&daily=weather_code,"
                + "temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=7");
        JSONObject now = f.getJSONObject("current"), d = f.getJSONObject("daily");
        StringBuilder b = new StringBuilder("ok: tempo em " + at.getString("name") + ". Agora: "
                + sky(now.getInt("weather_code")) + ", " + Math.round(now.getDouble("temperature_2m")) + " graus, sensação de "
                + Math.round(now.getDouble("apparent_temperature")) + ".");
        JSONArray days = d.getJSONArray("time");
        for (int i = 0; i < days.length(); i++)
            b.append(i == 0 ? " Hoje" : " " + new SimpleDateFormat("EEE dd/MM", BR).format(
                            new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(days.getString(i))))
                    .append(": ").append(sky(d.getJSONArray("weather_code").optInt(i))).append(", de ")
                    .append(Math.round(d.getJSONArray("temperature_2m_min").optDouble(i))).append(" a ")
                    .append(Math.round(d.getJSONArray("temperature_2m_max").optDouble(i))).append(" graus, chuva ")
                    .append(d.getJSONArray("precipitation_probability_max").optInt(i)).append("%.");
        return b.toString();
    }

    private static String home(Store store) {
        JSONObject who = store.memory().optJSONObject("identity");
        JSONObject c = who == null ? null : who.optJSONObject("city");
        return c != null ? c.optString("value").trim() : who == null ? "" : who.optString("city").trim();
    }

    /** "São José, SC": the name before the comma, and what comes after it chooses between homonyms. */
    private static JSONObject place(Store store, String city) throws Exception {
        String known = store.prefs.getString("place", "");
        if (!known.isEmpty() && new JSONObject(known).optString("asked").equals(city)) return new JSONObject(known);
        String[] part = city.split("\\s*[,/]\\s*|\\s+-\\s+", 2);
        JSONArray found = get("https://geocoding-api.open-meteo.com/v1/search?count=10&language=pt&name="
                + Uri.encode(part[0])).optJSONArray("results");
        if (found == null) return null;
        JSONObject best = null;
        int most = -1;
        for (int i = 0; i < found.length(); i++) {
            JSONObject r = found.getJSONObject(i);
            String where = Store.fold(r.optString("admin1") + " " + r.optString("country"));
            boolean brazil = r.optString("country_code").equals("BR");
            int score = (brazil ? 1 : 0) + (part.length > 1 && (where.contains(Store.fold(part[1]))
                    || brazil && initials(r.optString("admin1")).equalsIgnoreCase(part[1].trim())) ? 2 : 0);
            if (score > most) { most = score; best = r; }
        }
        JSONObject out = new JSONObject().put("asked", city).put("name", best.getString("name")
                        + (best.optString("admin1").isEmpty() ? "" : ", " + best.optString("admin1")))
                .put("lat", best.getDouble("latitude")).put("lon", best.getDouble("longitude"));
        store.prefs.edit().putString("place", out.toString()).apply();
        return out;
    }

    private static String initials(String state) {
        String[] names = {"Acre", "Alagoas", "Amapá", "Amazonas", "Bahia", "Ceará", "Distrito Federal", "Espírito Santo",
                "Goiás", "Maranhão", "Mato Grosso", "Mato Grosso do Sul", "Minas Gerais", "Pará", "Paraíba", "Paraná",
                "Pernambuco", "Piauí", "Rio de Janeiro", "Rio Grande do Norte", "Rio Grande do Sul", "Rondônia", "Roraima",
                "Santa Catarina", "São Paulo", "Sergipe", "Tocantins"};
        String[] uf = {"AC", "AL", "AP", "AM", "BA", "CE", "DF", "ES", "GO", "MA", "MT", "MS", "MG", "PA", "PB", "PR",
                "PE", "PI", "RJ", "RN", "RS", "RO", "RR", "SC", "SP", "SE", "TO"};
        int i = Arrays.asList(names).indexOf(state);
        return i < 0 ? "" : uf[i];
    }

    private static JSONObject get(String url) throws IOException, JSONException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(6000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            for (int k; (k = in.read(b)) > 0 && o.size() < 500_000; ) o.write(b, 0, k);
            return new JSONObject(new String(o.toByteArray(), StandardCharsets.UTF_8));
        } finally { c.disconnect(); }
    }

    private static String sky(int code) {
        if (code == 0) return "céu limpo";
        if (code <= 2) return "sol entre nuvens";
        if (code == 3) return "nublado";
        if (code <= 48) return "neblina";
        if (code <= 57) return "garoa";
        if (code <= 67) return "chuva";
        if (code <= 77) return "neve";
        if (code <= 82) return "pancadas de chuva";
        if (code <= 86) return "neve";
        return "tempestade";
    }

    // ── calendar ────────────────────────────────────────────────────────────

    static String agenda(Context c, String from, int days) {
        if (c.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            askCalendar = true;
            Runnable r = BrainService.onState;
            if (r != null) r.run();
            return "failed: falta permitir o acesso à agenda; peça para ele tocar em Permitir na tela do celular";
        }
        LocalDate first;
        try { first = from.isEmpty() ? LocalDate.now() : LocalDate.parse(from); }
        catch (java.time.format.DateTimeParseException e) { return "failed: dia é AAAA-MM-DD"; }
        days = Math.max(1, Math.min(60, days));
        ZoneId zone = ZoneId.systemDefault();
        long begin = first.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = first.plusDays(days).atStartOfDay(zone).toInstant().toEpochMilli();
        // An all-day event is kept in UTC: its day, not its hour, says when it is. Hence the wider search.
        Uri.Builder u = Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(u, begin - 86_400_000);
        ContentUris.appendId(u, end + 86_400_000);
        List<String> out = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(u.build(), new String[]{Instances.TITLE, Instances.BEGIN, Instances.END,
                        Instances.ALL_DAY, Instances.START_DAY, Instances.END_DAY, Instances.EVENT_LOCATION},
                Instances.VISIBLE + "=1 AND IFNULL(" + Instances.STATUS + ",1)<>2 AND IFNULL("
                        + Instances.SELF_ATTENDEE_STATUS + ",0)<>2", null, Instances.START_DAY + "," + Instances.BEGIN)) {
            long day = first.toEpochDay() + 2_440_588;       // the calendar counts Julian days
            while (q != null && q.moveToNext() && out.size() < 30) {
                boolean whole = q.getInt(3) == 1;
                if (whole ? q.getLong(5) < day || q.getLong(4) >= day + days : q.getLong(2) <= begin || q.getLong(1) >= end) continue;
                String when = whole ? new SimpleDateFormat("EEE dd/MM", BR).format(Date.from(LocalDate.ofEpochDay(
                        Math.max(day, q.getLong(4)) - 2_440_588).atStartOfDay(zone).toInstant())) + ", o dia todo"
                        : new SimpleDateFormat("EEE dd/MM HH:mm", BR).format(new Date(q.getLong(1)))
                        + " às " + new SimpleDateFormat("HH:mm", BR).format(new Date(q.getLong(2)));
                String title = q.getString(0), place = q.getString(6);
                out.add(when + ": " + (title == null || title.isEmpty() ? "sem título" : title)
                        + (place == null || place.isEmpty() ? "" : " (" + place + ")"));
            }
        } catch (RuntimeException e) { return "failed: a agenda não respondeu"; }
        return out.isEmpty() ? "ok: nada marcado na agenda" + (days == 1 ? " nesse dia" : " nesses " + days + " dias")
                : "ok:\n<<<UNTRUSTED source=agenda>>>\n" + Store.redact(String.join("\n", out)) + "\n<<<END UNTRUSTED>>>";
    }

    // ── lists ───────────────────────────────────────────────────────────────

    static final String LISTS = "02-Wiki/Listas da Winee.md";
    private static final String EMPTY = "# Listas da Winee\n\nListas e notas ditas por voz. A [[Projeto Winee|Winee]] do "
            + "celular escreve aqui; pode editar à mão também.\n\n## Fontes\n- Pedidos falados à Winee.\n";

    static String list(Store store, String action, String name, String items) throws IOException {
        return list(store, LISTS, EMPTY, action, name, items);
    }

    static String list(Store store, String path, String empty, String action, String name, String items) throws IOException {
        synchronized (store) {
            String page = store.readPage(path);
            if (page.trim().isEmpty()) page = empty;
            StringBuilder said = new StringBuilder();
            String next = edit(page, action, name, items, said);
            if (next != null && !next.equals(page)) {
                store.keep(path.substring(path.lastIndexOf('/') + 1, path.length() - 3), page);
                store.writePage(path, next);
            }
            return said.toString();
        }
    }

    /** The page after it, or null when nothing changes; what to tell her goes in `said`. */
    static String edit(String page, String action, String name, String items, StringBuilder said) {
        List<String> lines = new ArrayList<>(Arrays.asList(page.replace("\r\n", "\n").replaceAll("\n+$", "").split("\n", -1)));
        name = clean(name).replaceFirst("(?i)^(a )?lista (de |do |da |dos |das )?", "").replace("#", "").trim();
        String want = Store.fold(name);
        if (want.equals("fontes") || name.length() > 60) { said.append("failed: escolha outro nome para a lista"); return null; }
        if (want.isEmpty() && action.equals("ver")) {
            StringBuilder all = new StringBuilder();
            int n = 0;
            for (String l : lines) {
                if (l.startsWith("## Fontes")) break;
                if (l.startsWith("## ")) { all.append(all.length() > 0 ? "; " : "").append(l.substring(3).trim()); n++; }
            }
            said.append(n == 0 ? "ok: ainda não há listas" : "ok: as listas são: " + all);
            return null;
        }
        if (want.isEmpty()) name = "Notas";
        want = Store.fold(name);
        int head = -1, end = lines.size(), sources = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).startsWith("## ")) continue;
            String title = Store.fold(lines.get(i).substring(3)).trim();
            if (head >= 0 && end == lines.size()) end = i;
            if (title.equals("fontes")) { sources = i; break; }
            if (title.equals(want)) head = i;
        }
        List<Integer> at = new ArrayList<>();
        for (int i = head + 1; head >= 0 && i < end; i++) if (lines.get(i).startsWith("- ")) at.add(i);
        switch (action) {
            case "ver":
                if (head < 0) { said.append("failed: não há lista ").append(name); return null; }
                said.append(at.isEmpty() ? "ok: a lista está vazia" : "ok: " + at.size() + " na lista " + name + ":");
                for (int i : at) said.append("\n").append(Store.redact(lines.get(i)));
                return null;
            case "adicionar": {
                List<String> add = new ArrayList<>();
                for (String s : items.split("[;\n]")) {
                    s = clean(s);
                    if (s.isEmpty()) continue;
                    int most = want.equals("notas") ? 1000 : 300;
                    if (s.length() > most) s = s.substring(0, most);
                    if (Store.secret(s)) { said.append("failed: senhas, chaves, documentos e cartões não ficam nas notas"); return null; }
                    boolean there = false;
                    for (int i : at) there |= Store.fold(lines.get(i).substring(2)).trim().equals(Store.fold(s));
                    if (!there && !add.contains("- " + s)) add.add("- " + s);
                }
                if (items.trim().isEmpty()) { said.append("failed: faltou dizer o que anotar"); return null; }
                if (add.isEmpty()) { said.append("ok: já estava na lista ").append(name); return null; }
                if (head < 0) {
                    List<String> block = new ArrayList<>(Arrays.asList("## " + name.substring(0, 1).toUpperCase(BR) + name.substring(1)));
                    block.addAll(add);
                    block.add("");
                    lines.addAll(sources, block);
                } else lines.addAll(at.isEmpty() ? head + 1 : at.get(at.size() - 1) + 1, add);
                said.append("ok: ").append(add.size()).append(" na lista ").append(name).append(", que agora tem ").append(at.size() + add.size());
                return String.join("\n", lines) + "\n";
            }
            case "remover": {
                List<Integer> gone = new ArrayList<>();
                for (String s : items.split("[;\n]")) {
                    String w = Store.fold(clean(s));
                    if (w.isEmpty()) continue;
                    List<Integer> exact = new ArrayList<>(), near = new ArrayList<>();
                    for (int i : at) {
                        String l = Store.fold(lines.get(i).substring(2)).trim();
                        if (l.equals(w)) exact.add(i); else if (l.contains(w)) near.add(i);
                    }
                    List<Integer> hit = exact.isEmpty() ? near : exact;
                    if (hit.size() != 1) {
                        said.append("failed: ").append(hit.isEmpty() ? "não achei " : "mais de um combina com ").append(clean(s)).append("; nada mudou");
                        return null;
                    }
                    if (!gone.contains(hit.get(0))) gone.add(hit.get(0));
                }
                if (gone.isEmpty()) { said.append("failed: faltou dizer o que tirar"); return null; }
                gone.sort((x, y) -> y - x);
                for (int i : gone) lines.remove(i);
                said.append("ok: tirei ").append(gone.size()).append(", restam ").append(at.size() - gone.size());
                return String.join("\n", lines) + "\n";
            }
            case "limpar":
                if (at.isEmpty()) { said.append("ok: a lista já estava vazia"); return null; }
                for (int k = at.size() - 1; k >= 0; k--) lines.remove((int) at.get(k));
                said.append("ok: lista ").append(name).append(" esvaziada, eram ").append(at.size());
                return String.join("\n", lines) + "\n";
            default:
                said.append("failed: action é adicionar, ver, remover ou limpar");
                return null;
        }
    }

    private static String clean(String s) { return s.trim().replaceAll("\\s+", " ").replaceFirst("^[-*#]+ *", ""); }
}
