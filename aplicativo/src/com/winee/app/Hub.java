package com.winee.app;

import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The way to the brain, on the same Wi-Fi. Nothing of the person's is kept in this
 * phone but a ticket that opens their profile. The first brain found is remembered
 * by its key, and the ticket is never shown to another one.
 */
final class Hub {
    enum Status { SEARCHING, CONNECTED, NOT_FOUND, CHANGED }

    interface Screen {
        void status(Status s);
        void message(JSONObject m);
    }

    private static final int PORT = 47631;
    private final SharedPreferences prefs;
    private final Screen screen;
    private final ExecutorService out = Executors.newSingleThreadExecutor();
    private volatile boolean running = true;
    private volatile Wire wire;

    private final String version;

    Hub(SharedPreferences prefs, String version, Screen screen) {
        this.version = version;
        this.prefs = prefs;
        this.screen = screen;
        new Thread(this::loop, "Hub").start();
        Thread ping = new Thread(() -> {
            try {
                while (running) { Thread.sleep(15_000); send("ping"); }
            } catch (InterruptedException ignored) { }
        }, "Ping");
        ping.setDaemon(true);
        ping.start();
    }

    void close() {
        running = false;
        Wire w = wire;
        out.execute(() -> { if (w != null) w.close(); });
        out.shutdown();
    }

    /** kind, then name and value pairs. */
    void send(String kind, String... pairs) {
        try {
            JSONObject m = new JSONObject().put("t", kind);
            for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
            Wire w = wire;
            if (w == null || !running) return;
            out.execute(() -> { try { w.send(m); } catch (Exception e) { w.close(); } });
        } catch (JSONException | java.util.concurrent.RejectedExecutionException ignored) { }
    }

    void audio(short[] pcm) { send("audio", "d", text(pcm)); }

    /** Heard with the microphone off: the brain looks for "Winee Ative" in it, and for nothing else. */
    void command(short[] pcm) { send("cmd", "d", text(pcm)); }

    /** Heard while she speaks, and what was playing then: the brain looks for "para" in it, and for nothing else. */
    void over(short[] pcm, short[] played) { send("over", "d", text(pcm), "r", text(played)); }

    private static String text(short[] pcm) {
        ByteBuffer b = ByteBuffer.allocate(pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.asShortBuffer().put(pcm);
        return Base64.encodeToString(b.array(), Base64.NO_WRAP);
    }

    private void loop() {
        int failed = 0;
        while (running) {
            if (failed == 0) screen.status(Status.SEARCHING);
            boolean changed = false, talked = false;
            for (String host : candidates()) {
                if (!running) return;
                try { talk(host); talked = true; }
                catch (Other e) { changed = true; }
                catch (Exception e) {
                    android.util.Log.i("WineeApp", "central: " + e);
                    talked = wire != null;
                }
                wire = null;
                if (talked) break;
            }
            if (!running) return;
            failed = talked ? 0 : failed + 1;
            if (changed) screen.status(Status.CHANGED);
            else if (failed >= 2) screen.status(Status.NOT_FOUND);
            try { Thread.sleep(talked ? 1000 : 2500); } catch (InterruptedException e) { return; }
        }
    }

    private static final class Other extends IOException { }

    /** Until the connection ends, which is always an exception. */
    private void talk(String host) throws Exception {
        Wire w = null;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, PORT), 2500);
            s.setTcpNoDelay(true);
            s.setSoTimeout(10_000);
            w = new Wire(s, false);
            KeyPair mine = Wire.pair();
            byte[] n = new byte[16], pub = mine.getPublic().getEncoded();
            new SecureRandom().nextBytes(n);
            w.writeFrame(new JSONObject().put("guest", 1).put("n", Wire.hex(n)).put("k", Wire.hex(pub)).toString()
                    .getBytes(StandardCharsets.UTF_8));
            JSONObject a = new JSONObject(new String(w.readFrame(4096), StandardCharsets.UTF_8));
            if (!a.optBoolean("ok")) throw new IOException("recusou");
            String known = prefs.getString("central", ""), k = a.getString("k");
            if (!known.isEmpty() && !known.equals(k)) throw new Other();
            byte[] lasting = Wire.unhex(k), once = Wire.unhex(a.getString("e"));
            w.key = Wire.sessionKey(Wire.agree(mine.getPrivate(), lasting), Wire.agree(mine.getPrivate(), once),
                    n, Wire.unhex(a.getString("n")), pub, lasting, once);
            w.send(new JSONObject().put("t", "hello").put("token", prefs.getString("token", "")).put("version", version).put("wifi", 1));
            JSONObject first = w.receive(1 << 20);          // it could read us and we it: it holds that key
            prefs.edit().putString("central", k).putString("address", host).apply();
            s.setSoTimeout(45_000);
            wire = w;
            screen.status(Status.CONNECTED);
            screen.message(first);
            while (running) {
                JSONObject m = w.receive(1 << 20);
                if (m.optString("t").equals("token")) prefs.edit().putString("token", m.optString("token")).apply();
                else screen.message(m);
            }
        }
    }

    /** The one that answered last time, then whoever answers a call to the whole network. */
    private Set<String> candidates() {
        Set<String> all = new LinkedHashSet<>();
        String last = prefs.getString("address", "");
        if (!last.isEmpty()) all.add(last);
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            s.setSoTimeout(700);
            byte[] q = "WINEE?".getBytes(StandardCharsets.US_ASCII);
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
                if (n.isUp() && !n.isLoopback())
                    for (InterfaceAddress a : n.getInterfaceAddresses()) {
                        InetAddress b = a.getBroadcast();
                        if (b != null) try { s.send(new DatagramPacket(q, q.length, b, PORT)); } catch (IOException ignored) { }
                    }
            byte[] buf = new byte[32];
            while (all.size() < 6) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                if (new String(buf, 0, p.getLength(), StandardCharsets.US_ASCII).equals("WINEE!")) all.add(p.getAddress().getHostAddress());
            }
        } catch (SocketTimeoutException ignored) {
        } catch (IOException e) { android.util.Log.i("WineeApp", "busca: " + e); }
        return all;
    }
}
