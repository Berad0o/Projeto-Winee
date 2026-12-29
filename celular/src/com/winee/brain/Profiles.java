package com.winee.brain;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Who may talk to this brain from another phone, and what each one told it.
 * A profile's memories are pages under 03-Perfis/<name>/ in the vault, where the
 * owner can read them in Obsidian. Passwords are kept only as salted hashes, here.
 */
final class Profiles {
    static final String DIR = "03-Perfis/";
    private static final String ADMIN = "adm";
    private static final int TRIES = 5, MOST = 50, FACTS = 200;
    private static final long WAIT = 5 * 60_000;
    private static final Pattern FACT = Pattern.compile("^- \\*\\*(.+?):\\*\\* (.*?)(?: \\*\\(\\d\\d/\\d\\d/\\d{4}\\)\\*)?$");
    private static final List<String> DIGITS = Arrays.asList("zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove");

    private final Store store;
    private final SharedPreferences prefs;
    private final SecureRandom random = new SecureRandom();

    Profiles(Store store, SharedPreferences prefs) {
        this.store = store;
        this.prefs = prefs;
        try {
            if (!prefs.contains(ADMIN)) save(ADMIN, new JSONObject().put("created", today()));
            adminPage();
            basePage();
        } catch (Exception e) { Log.add("Perfis: " + e.getMessage()); }
    }

    // ── who ─────────────────────────────────────────────────────────────────

    boolean isAdmin(String id) { return ADMIN.equals(id); }

    String owner() { String u = store.prefs.getString("user", ""); return u.isEmpty() ? "o administrador" : u; }

    synchronized String name(String id) {
        if (isAdmin(id)) { String u = store.prefs.getString("user", ""); return u.isEmpty() ? "ADM" : u + " ADM"; }
        JSONObject p = get(id);
        return p == null ? "" : p.optString("name");
    }

    /** The owner's first, then by name. */
    synchronized List<String> ids() {
        List<String> out = new ArrayList<>(prefs.getAll().keySet());
        out.remove(ADMIN);
        java.util.Collections.sort(out);
        out.add(0, ADMIN);
        return out;
    }

    synchronized boolean hasPassword(String id) { JSONObject p = get(id); return p != null && p.has("hash"); }

    /** What tells two names apart: "Ana Lú" and "ana lu" are the same person's. */
    private static String key(String name) { return Store.fold(name).replaceAll("[^a-z0-9]", ""); }

    private String find(String name) {
        String k = key(name);
        if (k.isEmpty()) return null;
        if (k.equals(ADMIN) || k.equals(key(name(ADMIN))) || k.equals(key(store.prefs.getString("user", "")))) return ADMIN;
        return prefs.contains(k) ? k : null;
    }

    /** The name as it will be kept; IllegalArgumentException says why it cannot be. */
    synchronized String free(String name) {
        name = name.trim().replaceAll("\\s+", " ");
        String k = key(name);
        if (!name.matches("[\\p{L}\\p{N}][\\p{L}\\p{N} -]{0,28}[\\p{L}\\p{N}]") || k.length() < 2)
            throw new IllegalArgumentException("o nome precisa ter de 2 a 30 letras ou números");
        // It becomes a folder on the PC too, and nobody may pass for the owner.
        if (k.matches("con|prn|aux|nul|(com|lpt)\\d") || k.endsWith(ADMIN)
                || Store.fold(name).matches(".*\\b(adm|admin|administradora?)\\b.*")
                || k.equals("winee") || k.equals(key(store.prefs.getString("user", ""))))
            throw new IllegalArgumentException("esse nome é reservado; escolha outro");
        if (prefs.contains(k)) throw new IllegalArgumentException("já existe um perfil com esse nome; escolha outro ou entre nele com a senha");
        if (prefs.getAll().size() > MOST) throw new IllegalArgumentException("não cabem mais perfis na central");
        return name;
    }

    synchronized String create(String name, String password) throws Exception {
        name = free(name);
        String id = key(name);
        JSONObject p = new JSONObject().put("name", name).put("created", today());
        lock(p, plain(password, 4));
        store.folderBack(folder(name));
        store.writePage(facts(name), "# Memórias de " + name + "\n\nPerfil criado em " + today()
                + ". A Winee desta pessoa escreve aqui.\n\n## Memórias\n");
        save(id, p);
        Log.add("Perfil " + name + " criado.");
        return id;
    }

    synchronized void remove(String id) throws IOException {
        if (isAdmin(id) || get(id) == null) throw new IOException("esse perfil não pode ser apagado");
        String name = name(id);
        prefs.edit().remove(id).commit();
        store.removeFolder(folder(name));
        Log.add("Perfil " + name + " apagado.");
    }

    // ── the password ────────────────────────────────────────────────────────

    /** Spoken or typed, it is the same: "um dois três quatro" is 1234, and capitals and accents do not count. */
    static String plain(String said, int least) {
        String[] words = Store.fold(said).trim().split("[^a-z0-9]+");
        StringBuilder all = new StringBuilder(), digits = new StringBuilder();
        boolean numbers = true;
        for (String w : words) {
            all.append(w);
            int d = w.equals("meia") ? 6 : w.equals("uma") ? 1 : w.equals("duas") ? 2 : DIGITS.indexOf(w);
            if (d >= 0) digits.append(d); else if (w.matches("\\d+")) digits.append(w); else if (!w.isEmpty()) numbers = false;
        }
        String out = (numbers ? digits : all).toString();
        if (out.length() < least) throw new IllegalArgumentException("a senha precisa ter pelo menos " + least + " letras ou números");
        if (out.length() > 60) throw new IllegalArgumentException("a senha é comprida demais");
        return out;
    }

    private void lock(JSONObject p, String password) throws Exception {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        p.put("salt", Wire.hex(salt)).put("hash", Wire.hex(hash(password, salt)));
        p.remove("tokens");                                // whoever was in has to come in again
        p.remove("fails");
        p.remove("until");
    }

    private static byte[] hash(String password, byte[] salt) throws Exception {
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(new PBEKeySpec(password.toCharArray(), salt, 120_000, 256)).getEncoded();
    }

    synchronized void password(String id, String said) throws Exception {
        JSONObject p = get(id);
        if (p == null) throw new IllegalArgumentException("perfil desconhecido");
        lock(p, plain(said, 4));
        save(id, p);
    }

    /** The profile, when name and password match. One at a time, and after five wrong ones it waits, longer each time. */
    synchronized String enter(String name, String said) throws Exception {
        String id = find(name);
        JSONObject p = id == null ? null : get(id);
        if (p == null || !p.has("hash")) throw new IllegalArgumentException("nome ou senha não conferem");
        long now = System.currentTimeMillis();
        if (now < p.optLong("until")) throw new IllegalArgumentException("muitas tentativas erradas; tente de novo em "
                + ((p.optLong("until") - now) / 60_000 + 1) + " minutos");
        int fails = p.optInt("fails") + 1;
        // Counted before it is compared: cutting the connection halfway gives no free try.
        save(id, p.put("fails", fails).put("until", fails % TRIES == 0 ? now + WAIT * (1L << Math.min(fails / TRIES - 1, 5)) : 0));
        String given;
        try { given = plain(said, 1); } catch (IllegalArgumentException e) { given = ""; }
        if (!MessageDigest.isEqual(hash(given, Wire.unhex(p.getString("salt"))), Wire.unhex(p.getString("hash"))))
            throw new IllegalArgumentException("nome ou senha não conferem");
        p.remove("fails");
        p.remove("until");
        save(id, p);
        return id;
    }

    /** Kept by that phone, so it does not ask for the password every time. */
    synchronized String token(String id) throws Exception {
        byte[] t = new byte[32];
        random.nextBytes(t);
        JSONObject p = get(id);
        JSONArray all = p.optJSONArray("tokens"), kept = new JSONArray();
        for (int i = Math.max(0, all == null ? 0 : all.length() - 9); all != null && i < all.length(); i++) kept.put(all.getString(i));
        save(id, p.put("tokens", kept.put(digest(Wire.hex(t)))));
        return Wire.hex(t);
    }

    synchronized String byToken(String token) throws Exception {
        if (!token.matches("[0-9a-f]{64}")) return null;
        String d = digest(token);
        for (String id : ids()) {
            JSONArray all = get(id).optJSONArray("tokens");
            for (int i = 0; all != null && i < all.length(); i++) if (all.getString(i).equals(d)) return id;
        }
        return null;
    }

    synchronized void dropToken(String token) throws Exception {
        String id = byToken(token), d = digest(token);
        if (id == null) return;
        JSONObject p = get(id);
        JSONArray all = p.getJSONArray("tokens"), kept = new JSONArray();
        for (int i = 0; i < all.length(); i++) if (!all.getString(i).equals(d)) kept.put(all.getString(i));
        save(id, p.put("tokens", kept));
    }

    private static String digest(String s) throws Exception {
        return Wire.hex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
    }

    private JSONObject get(String id) {
        try { return prefs.contains(id) ? new JSONObject(prefs.getString(id, "{}")) : null; }
        catch (JSONException e) { return null; }
    }

    private void save(String id, JSONObject p) { prefs.edit().putString(id, p.toString()).commit(); }

    // ── modes, and the pages for their own screen ──────────────────────────

    synchronized JSONObject modes(String id) {
        JSONObject p = get(id), m = p == null ? null : p.optJSONObject("modes");
        return m == null ? new JSONObject() : m;
    }

    synchronized void modes(String id, JSONObject m) {
        JSONObject p = get(id);
        if (p != null) try { save(id, p.put("modes", m)); } catch (JSONException ignored) { }
    }

    /** What is this person's to read: their own folder, or everything for the owner. Short of a frame's limit. */
    JSONArray notes(String id) throws Exception {
        JSONArray out = new JSONArray();
        String mine = folder(name(id));
        int room = 300_000;
        for (String path : isAdmin(id) ? store.allPages() : store.allPages().stream().filter(p -> p.startsWith(mine))
                .collect(java.util.stream.Collectors.toList())) {
            String text = Store.redact(store.readPage(path));
            if (text.length() > 30_000) text = text.substring(0, 30_000) + "\n\n(continua no Obsidian)";
            if ((room -= text.length() + path.length()) < 0) break;
            // Under their own name, not under the owner's folders.
            out.put(new JSONObject().put("path", isAdmin(id) ? path : path.substring(mine.length())).put("text", text));
        }
        return out;
    }

    // ── what each one told her ──────────────────────────────────────────────

    private static String folder(String name) { return DIR + name + "/"; }

    private static String facts(String name) { return folder(name) + "Memórias de " + name + ".md"; }

    private static String today() { return new SimpleDateFormat("dd/MM/yyyy", Locale.US).format(new Date()); }

    /** The owner's profile is the notes and memories that already exist; its page only says so. */
    private void adminPage() throws IOException {
        String name = name(ADMIN), path = folder(name) + "Perfil " + name + ".md";
        if (name.equals("ADM") || !store.readPage(path).isEmpty()) return;
        store.writePage(path, "# Perfil " + name + "\n\nO perfil do administrador: o único que controla o PC e vê os outros perfis.\n\n"
                + "- Quem é: [[Sobre Mim]]\n- Como responder: [[Como Responder]]\n- Memórias: em [[Projeto Winee]]\n- Listas: [[Listas da Winee]]\n");
    }

    // ── what every Winee knows of herself ───────────────────────────────────

    /** Everything in this folder may be told to anyone. Apart from 02-Wiki on purpose: nothing of the owner's falls in here. */
    static final String BASE = "04-Base/";

    private void basePage() throws IOException {
        if (store.allPages().stream().anyMatch(p -> p.startsWith(BASE))) return;
        store.writePage(BASE + "Memória Base da Winee.md", "# Memória Base da Winee\n\n"
                + "%% O que a Winee de qualquer pessoa sabe sobre ela mesma. Tudo o que estiver na pasta 04-Base pode ser dito a qualquer um: não escreva nada pessoal "
                + "aqui. Pode editar: vale a partir da próxima conversa. %%\n\n"
                + "## Nome\n- Winee. Fala-se “uíni”.\n\n"
                + "## O significado do nome\n- W.I.N.E.E.: Wireless Intelligent Network for Everyday Engineering.\n"
                + "- Em português: Rede Inteligente Sem Fio para a Engenharia do Dia a Dia.\n\n"
                + "## O porquê do nome\n- Cada palavra diz o que ela é: sem fio, porque conversa por voz com vários aparelhos; inteligente, porque usa inteligência "
                + "artificial; rede, porque liga esses aparelhos entre si; do dia a dia, porque ajuda nas tarefas comuns.\n\n"
                + "## Quem fez\n- " + owner() + ", que é o administrador. A primeira versão partiu do MARK LVIII, de FatihMakes.\n- A inteligência usada na conversa é o Google Gemini.\n\n"
                + "## O que ela faz no celular\n- Conversa por voz ou por texto e responde perguntas.\n- Guarda memórias da pessoa, separadas por perfil, com senha.\n"
                + "- Cria notas e listas, como a de compras.\n- Marca alarmes, timers e lembretes, que tocam mesmo com o aplicativo fechado.\n"
                + "- Diz o tempo agora e nos próximos 7 dias.\n- Tem modo noturno, que fala baixo e pode ter horário, e modo fúria, de brincadeira.\n"
                + "- “Winee Ative” e “Winee Desative” ligam e desligam o microfone, com o aplicativo aberto. “Para” interrompe a fala.\n- “Desinstalar”, por voz ou escrito, abre a "
                + "desinstalação.\n\n"
                + "## O que ela não faz no celular\n- Não controla computadores: isso é só do administrador.\n- Não pesquisa na internet, fora o tempo.\n"
                + "- Não ouve com o aplicativo fechado.\n- Só conversa no mesmo Wi-Fi da central, a Winee Cérebro.\n\n"
                + "## Fontes\n- Página do projeto, escolhida para ser pública.\n");
    }

    /** For a guest's prompt: without links, comments and sources. */
    String base() throws IOException {
        StringBuilder b = new StringBuilder();
        for (String p : store.allPages()) if (p.startsWith(BASE)) b.append(Store.redact(store.readPage(p).replace("\r\n", "\n").replaceAll("(?s)%%.*?%%", "")
                .replaceAll("(?ms)^## Fontes.*", "").replaceFirst("^\\uFEFF?# .*\n?", "").replaceAll("\\[\\[(?:[^\\]|]*\\|)?([^\\]]*)]]", "$1").replace("**", "")
                .replaceAll("\n{2,}", "\n").trim())).append('\n');
        return b.length() > 6000 ? b.substring(0, 6000) : b.toString();
    }

    void remember(String id, String key, String value) throws Exception {
        key = line(key).replace("*", "").replace(":", "");
        value = line(value);
        if (key.isEmpty() || value.isEmpty()) throw new IllegalArgumentException("faltou o fato");
        if (key.length() > 60) key = key.substring(0, 60);
        if (value.length() > 380) value = value.substring(0, 380);
        if (Store.secret(key + ": " + value)) throw new IllegalArgumentException("senhas, documentos e cartões não são guardados");
        if (isAdmin(id)) { store.remember("notes", key, value); return; }
        String fact = "- **" + key + ":** " + value + " *(" + today() + ")*";
        synchronized (store) {
            List<String> lines = lines(id);
            int at = at(lines, key);
            if (at >= 0) lines.set(at, fact);
            else {
                if (lines.stream().filter(l -> l.startsWith("- ")).count() >= FACTS)
                    throw new IllegalArgumentException("a memória deste perfil está cheia; peça para esquecer algo antes");
                lines.add(fact);
            }
            store.writePage(facts(name(id)), String.join("\n", lines) + "\n");
        }
    }

    boolean forget(String id, String key) throws Exception {
        if (isAdmin(id)) return store.forget(key);
        synchronized (store) {
            List<String> lines = lines(id);
            int at = at(lines, key);
            if (at < 0) return false;
            lines.remove(at);
            store.writePage(facts(name(id)), String.join("\n", lines) + "\n");
            return true;
        }
    }

    private List<String> lines(String id) throws IOException {
        if (get(id) == null) throw new IOException("esse perfil não existe mais");
        return new ArrayList<>(Arrays.asList(store.readPage(facts(name(id))).replace("\r\n", "\n").replaceAll("\n+$", "").split("\n", -1)));
    }

    private static int at(List<String> lines, String key) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = FACT.matcher(lines.get(i));
            if (m.matches() && key(m.group(1)).equals(key(key))) return i;
        }
        return -1;
    }

    static final String CALL = "como chamar";

    /** What this person wants to be called; without a choice, the profile's name. */
    String call(String id) {
        if (isAdmin(id)) return store.prefs.getString("user", "");
        try { String s = fact(id, CALL); return s.isEmpty() ? name(id) : s; } catch (IOException e) { return name(id); }
    }

    /** As it will be said and kept. */
    static String callName(String said) {
        String s = line(said).replaceAll("[*:]", "").trim();
        if (s.isEmpty() || s.length() > 40 || !s.matches(".*\\p{L}.*")) throw new IllegalArgumentException("diga um nome ou apelido de até 40 letras");
        return s;
    }

    String fact(String id, String key) throws IOException {
        List<String> lines = lines(id);
        int i = at(lines, key);
        if (i < 0) return "";
        Matcher m = FACT.matcher(lines.get(i));
        return m.matches() ? m.group(2).trim() : "";
    }

    /** For the prompt. */
    String known(String id) throws IOException {
        StringBuilder b = new StringBuilder();
        if (isAdmin(id)) {
            for (String f : store.facts("")) if (b.length() < 7000) b.append(Store.redact(f)).append('\n');
            return b + store.digest(8000, 1500);
        }
        List<String> lines = lines(id);
        for (int i = lines.size() - 1; i >= 0 && b.length() < 9000; i--)          // the newest, if they do not all fit
            if (lines.get(i).startsWith("- ")) b.append(Store.redact(lines.get(i).replaceAll(" \\*\\([\\d/]+\\)\\*$", "").replace("**", ""))).append('\n');
        return b.toString();
    }

    String list(String id, String action, String name, String items) throws IOException {
        if (isAdmin(id)) return Day.list(store, action, name, items);
        String who = name(id);
        if (get(id) == null) throw new IOException("esse perfil não existe mais");
        return Day.list(store, folder(who) + "Listas de " + who + ".md", "# Listas de " + who
                + "\n\nListas e notas ditas por voz.\n\n## Fontes\n- Pedidos falados à Winee.\n", action, name, items);
    }

    private static String line(String s) { return s.trim().replaceAll("[\\s\\p{Cntrl}]+", " ").replaceAll("[\\[\\]<>%]", ""); }
}
