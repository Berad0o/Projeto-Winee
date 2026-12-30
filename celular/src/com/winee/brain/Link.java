package com.winee.brain;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * The hub: the PC and the notebook connect here, each under its own id.
 *
 * Frames are a 4-byte length and a payload. The first frame each way is plain
 * JSON with a random number; everything after it is AES-256-GCM under a key made
 * from both numbers and the secret agreed on when pairing. Pairing uses a code
 * shown on this screen, good once, for five minutes and five attempts; the code
 * also carries this phone's address, so it works across the house's routers.
 */
final class Link {
    static final int PORT = 47631;
    private static final int MAX = 32 * 1024 * 1024;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final Store store;
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private volatile boolean running;
    private ServerSocket server;
    private DatagramSocket udp;
    private String code;
    private long codeUntil;
    private int codeTries;
    Runnable onPeers = () -> { };
    volatile int toolsVersion;                           // moves when a computer offers something else

    /** What the computers ask of the service. */
    interface Host {
        JSONObject route(boolean now);
        void setRoute(String mic, String voice);
        /** This device's microphone is open for requests now. */
        boolean hears();
        void playRemote(Peer from, byte[] pcm24k);
        void endRemote(Peer from);
        void stopRemote(Peer from);
        /** A voice is being heard there, with the microphone on for this long. */
        void voice(Peer p, long onFor);
        /** It is speaking aloud there, or stopped. */
        void speaks(Peer p, boolean on);
        /** Its own conversation cost this much. */
        void used(long tokens);
        /** A command from a computer; returns what to tell it. */
        String command(String name, JSONObject args);
    }
    Host host;
    volatile Guests guests;

    Link(Store store) { this.store = store; }

    void start() {
        running = true;
        new Thread(this::serve, "Link").start();
        new Thread(this::answerDiscovery, "LinkUdp").start();
    }

    void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        if (udp != null) udp.close();
        for (Peer p : peers.values()) p.close();
    }

    synchronized String newCode() {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        code = b.toString();
        codeUntil = System.currentTimeMillis() + 5 * 60_000;
        codeTries = 0;
        long ip = 0;
        for (String part : address().split("\\.")) ip = ip * 256 + Integer.parseInt(part);
        for (int i = 6; i >= 0; i--) b.append(ALPHABET.charAt((int) (ip >> (5 * i)) & 31));
        return b.insert(12, '-').insert(8, '-').insert(4, '-').toString();
    }

    private synchronized String liveCode() {
        return code != null && System.currentTimeMillis() < codeUntil && codeTries < 5 ? code : null;
    }

    /** Both may have heard a sentence: the one turned on last answers it, the PC when it was together. */
    static boolean pcTakes(JSONObject claim, long ourAge) {
        return claim != null && (claim.optBoolean("speaking")
                || claim.optBoolean("on") && claim.optDouble("age", 0) * 1000 <= ourAge + 3000);
    }

    Peer peer(String id) { return peers.get(id); }

    Iterable<Peer> connected() { return peers.values(); }

    /** Paired once, here now or not. */
    boolean knows(String id) { return store.prefs.contains("peer_" + id); }

    void tellAll(JSONObject m) {
        for (Peer p : peers.values()) new Thread(() -> {
            try { p.send(m); } catch (Exception e) { p.close(); }
        }).start();
    }

    // ── listening ───────────────────────────────────────────────────────────

    private void serve() {
        while (running) {
            try {
                server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(PORT));
                while (running) {
                    Socket s = server.accept();
                    new Thread(() -> handle(s), "Peer").start();
                }
            } catch (IOException e) {
                if (!running) return;
                Log.add("Rede: " + e.getMessage());
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { return; }
            }
        }
    }

    private void answerDiscovery() {
        byte[] buf = new byte[256];
        while (running) {
            try {
                udp = new DatagramSocket(null);
                udp.setReuseAddress(true);
                udp.bind(new InetSocketAddress(PORT));
                while (running) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    udp.receive(p);
                    if (!"WINEE?".equals(new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII)))
                        continue;
                    byte[] a = "WINEE!".getBytes(StandardCharsets.US_ASCII);
                    udp.send(new DatagramPacket(a, a.length, p.getSocketAddress()));
                }
            } catch (IOException e) {
                if (!running) return;
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { return; }
            }
        }
    }

    private void handle(Socket s) {
        Peer p = new Peer(s);
        try {
            s.setTcpNoDelay(true);
            s.setSoTimeout(15_000);
            JSONObject hi = new JSONObject(new String(p.readFrame(2048), StandardCharsets.UTF_8));
            byte[] theirs = Wire.unhex(hi.getString("n"));
            if (hi.optInt("guest") == 1) {                // someone else's phone: never one of `peers`
                if (guests != null) guests.serve(p, hi, theirs);
                return;
            }
            byte[] ours = new byte[16];
            random.nextBytes(ours);
            JSONObject answer = new JSONObject().put("n", Wire.hex(ours));
            byte[] salt = Wire.join(theirs, ours);
            if (hi.optBoolean("pair")) {
                String c = liveCode();
                p.writeFrame(answer.put("ok", c != null).toString().getBytes(StandardCharsets.UTF_8));
                if (c == null) return;
                synchronized (this) { codeTries++; }
                SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
                p.key = f.generateSecret(new PBEKeySpec(c.toCharArray(), salt, 200_000, 256)).getEncoded();
                pair(p);
                return;
            }
            String id = hi.getString("id");
            String secret = store.prefs.getString("peer_" + id, null);
            p.writeFrame(answer.put("ok", secret != null).toString().getBytes(StandardCharsets.UTF_8));
            if (secret == null) return;
            p.key = Wire.hmac(Wire.unhex(secret), salt);
            JSONObject hello = p.receive();                 // only the owner of the key gets here
            p.id = id;
            p.name = hello.optString("name", id);
            p.mac = hello.optString("mac");
            p.version = hello.optString("version");
            p.tools = hello.optJSONArray("tools");
            settings(hello.optJSONObject("settings"));
            // Kept, so a moment without network does not make the assistant forget what it can do.
            String offers = p.tools == null ? "[]" : p.tools.toString();
            boolean other = !offers.equals(store.prefs.getString("tools_" + id, null));
            if (other) store.prefs.edit().putString("tools_" + id, offers).putString("name_" + id, p.name).apply();
            if (!p.mac.isEmpty())
                store.prefs.edit().putString("mac_" + id, p.mac).putString("name_" + id, p.name).apply();
            if (!p.version.isEmpty()) store.prefs.edit().putString("version_" + id, p.version).apply();
            Peer old = peers.put(id, p);
            if (old != null) old.close();
            if (other) toolsVersion++;
            p.send(new JSONObject().put("t", "hello").put("addrs", addresses()));
            if (host != null) p.send(host.route(false));          // the others hear of it through onPeers
            Log.add(p.name + " conectado.");
            onPeers.run();
            s.setSoTimeout(45_000);                         // it pings every 15 s
            while (running) receive(p, p.receive());
        } catch (Exception e) {
            android.util.Log.i("Winee", "peer: " + e);
        } finally {
            p.close();
            if (p.id != null && peers.remove(p.id, p)) {
                Log.add(p.name + " desconectado.");
                onPeers.run();
            }
        }
    }

    private void pair(Peer p) throws Exception {
        JSONObject m;
        try {
            m = p.receive();
        } catch (javax.crypto.AEADBadTagException e) {
            Log.add("Código de pareamento errado.");
            return;
        }
        String secret = m.getString("key");
        if (Wire.unhex(secret).length != 32) return;
        synchronized (this) { code = null; }
        store.prefs.edit().putString("peer_" + m.getString("id"), secret)
                .putString("name_" + m.getString("id"), m.optString("name")).commit();
        settings(m.optJSONObject("settings"));
        p.send(new JSONObject().put("t", "paired"));
        Log.add(m.optString("name", "Aparelho") + " pareado.");
        onPeers.run();
    }

    private void settings(JSONObject s) {
        if (s == null) return;
        android.content.SharedPreferences.Editor e = store.prefs.edit();
        for (String k : new String[]{"gemini", "model", "voice", "user"})
            if (!s.optString(k).isEmpty()) e.putString(k, s.optString(k));
        e.apply();
    }

    private void receive(Peer p, JSONObject m) throws Exception {
        switch (m.optString("t")) {
            case "ping": p.send(new JSONObject().put("t", "pong")); break;
            case "pull": p.send(store.snapshot()); break;
            case "push": {
                boolean ok = store.apply(m);
                p.send(new JSONObject().put("t", "applied").put("ok", ok));
                if (ok && store.news) for (Peer o : peers.values())
                    if (o != p) try { o.send(new JSONObject().put("t", "changed")); } catch (Exception ignored) { }   // it reconnects and syncs
                break;
            }
            case "mine": p.claims.offer(m); break;
            case "set_route": if (host != null) host.setRoute(m.optString("mic"), m.optString("voice")); break;
            case "audio":
                if (host != null) host.playRemote(p, android.util.Base64.decode(m.optString("d"), 0));
                break;
            case "audio_end": if (host != null) host.endRemote(p); break;
            case "voice": if (host != null) host.voice(p, (long) (m.optDouble("age", 0) * 1000)); break;
            case "speaking": if (host != null) host.speaks(p, m.optBoolean("on")); break;
            case "used": if (host != null) host.used(m.optLong("tokens")); break;
            case "audio_stop": if (host != null) host.stopRemote(p); break;
            case "call":
                new Thread(() -> {
                    try {
                        String r = host == null ? "status=failed" : host.command(m.optString("name"), args(m));
                        p.send(new JSONObject().put("t", "result").put("id", m.optInt("id")).put("result", r));
                    } catch (Exception e) { p.close(); }
                }, "PeerCall").start();
                break;
            case "tools": p.tools = m.optJSONArray("tools"); break;
            case "result":
                SynchronousQueue<String> q = p.waiting.get(m.optInt("id"));
                if (q != null) q.offer(m.optString("result"), 1, TimeUnit.SECONDS);
                break;
            default: break;
        }
    }

    private static JSONObject args(JSONObject m) {
        JSONObject a = m.optJSONObject("args");
        return a == null ? new JSONObject() : a;
    }

    // ── one device ──────────────────────────────────────────────────────────

    static final class Peer extends Wire {
        final Map<Integer, SynchronousQueue<String>> waiting = new ConcurrentHashMap<>();
        final java.util.concurrent.ArrayBlockingQueue<JSONObject> claims =
                new java.util.concurrent.ArrayBlockingQueue<>(4);
        private final AtomicInteger calls = new AtomicInteger();
        String id, name = "", mac = "", version = "";
        volatile boolean speaking;
        // Whose turn it is (BrainService): when it last heard someone, since when its microphone
        // is on, until when it was asked to stay quiet, and when it last got another one's answer to play.
        volatile long voiceAt, onSince, quietUntil, playsFor;
        volatile boolean told;
        JSONArray tools;

        Peer(Socket s) { super(s, true); }

        /** Did it hear the same sentence? Asked in under half a second; null without an answer. */
        JSONObject claims() {
            try {
                claims.clear();
                send(new JSONObject().put("t", "heard"));
                return claims.poll(450, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                return null;
            }
        }

        /** Run a tool there and wait for what it says. */
        String call(String tool, JSONObject args) throws Exception {
            int n = calls.incrementAndGet();
            SynchronousQueue<String> q = new SynchronousQueue<>();
            waiting.put(n, q);
            try {
                send(new JSONObject().put("t", "call").put("id", n).put("name", tool).put("args", args));
                long end = System.currentTimeMillis() + 60_000;
                while (System.currentTimeMillis() < end) {
                    String r = q.poll(500, TimeUnit.MILLISECONDS);
                    if (r != null) return r;
                    if (socket.isClosed()) return "status=failed reason=\"" + name + " desconectou\"";
                }
                return "status=unverified reason=\"" + name + " não respondeu em 60 segundos\"";
            } finally {
                waiting.remove(n);
            }
        }

        JSONObject receive() throws Exception { return receive(MAX); }
    }

    /** The address on the house's own network, before any VPN one. */
    static String address() {
        JSONArray all = addresses();
        for (int i = 0; i < all.length(); i++)
            if (all.optString(i).matches("(192\\.168|10|172\\.(1[6-9]|2\\d|3[01]))\\..*")) return all.optString(i);
        return all.length() > 0 ? all.optString(0) : "0.0.0.0";
    }

    // ── the network ─────────────────────────────────────────────────────────

    /** The Wi-Fi's first; the little networks that Bluetooth and the cable make come last: nobody else is on them. */
    private static int far(NetworkInterface n) {
        return n.getName().startsWith("wlan") ? 0 : n.getName().matches("(bt-pan|bnep|rndis|usb|ncm|p2p).*") ? 2 : 1;
    }

    static JSONArray addresses() {
        JSONArray out = new JSONArray();
        try {
            java.util.List<NetworkInterface> all = Collections.list(NetworkInterface.getNetworkInterfaces());
            all.sort(java.util.Comparator.comparingInt(Link::far));
            for (NetworkInterface n : all)
                if (n.isUp() && !n.isLoopback())
                    for (InetAddress a : Collections.list(n.getInetAddresses()))
                        if (a instanceof Inet4Address) out.put(a.getHostAddress());
        } catch (IOException ignored) { }
        return out;
    }

    /** Wake-on-LAN, to every network this phone is on. */
    static int wake(String mac) throws IOException {
        byte[] m = Wire.unhex(mac.replaceAll("[^0-9A-Fa-f]", ""));
        if (m.length != 6) throw new IOException("endereço da placa de rede desconhecido");
        ByteBuffer b = ByteBuffer.allocate(102);
        for (int i = 0; i < 6; i++) b.put((byte) 0xFF);
        for (int i = 0; i < 16; i++) b.put(m);
        int sent = 0;
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InterfaceAddress a : n.getInterfaceAddresses())
                    if (a.getBroadcast() != null)
                        for (int i = 0; i < 3; i++) {
                            s.send(new DatagramPacket(b.array(), 102, a.getBroadcast(), 9));
                            sent++;
                        }
            }
        }
        return sent;
    }
}
