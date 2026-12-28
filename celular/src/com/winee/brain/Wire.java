package com.winee.brain;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One encrypted connection: a 4-byte length and AES-256-GCM. The app for other phones is built with this file too. */
class Wire {
    final Socket socket;
    byte[] key;
    private final int side;                              // 1 is the brain, 2 who calls it
    private long sent, received;

    Wire(Socket s, boolean brain) { socket = s; side = brain ? 1 : 2; }

    void close() { try { socket.close(); } catch (IOException ignored) { } }

    synchronized void send(JSONObject m) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), iv(side, sent++));
        writeFrame(c.doFinal(m.toString().getBytes(StandardCharsets.UTF_8)));
    }

    JSONObject receive(int max) throws Exception {
        byte[] b = readFrame(max);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), iv(3 - side, received++));
        return new JSONObject(new String(c.doFinal(b), StandardCharsets.UTF_8));
    }

    private static GCMParameterSpec iv(int side, long n) {
        return new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(side).putLong(n).array());
    }

    void writeFrame(byte[] b) throws IOException {
        DataOutputStream o = new DataOutputStream(socket.getOutputStream());
        o.write(ByteBuffer.allocate(4 + b.length).putInt(b.length).put(b).array());
        o.flush();
    }

    byte[] readFrame(int max) throws IOException {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        int n = in.readInt();
        if (n < 1 || n > max) throw new IOException("quadro inválido");
        // Read as it comes: a stranger's claimed length reserves nothing.
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(n, 65536));
        byte[] b = new byte[Math.min(n, 65536)];
        while (out.size() < n) {
            int k = in.read(b, 0, Math.min(b.length, n - out.size()));
            if (k < 0) throw new IOException("fim da conexão");
            out.write(b, 0, k);
        }
        return out.toByteArray();
    }

    // ── a key for two that share no code ────────────────────────────────────

    static KeyPair pair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    /** What both sides can work out and nobody listening can. */
    static byte[] agree(PrivateKey mine, byte[] theirs) throws Exception {
        KeyAgreement a = KeyAgreement.getInstance("ECDH");
        a.init(mine);
        a.doPhase(KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(theirs)), true);
        return a.generateSecret();
    }

    /** From the brain's lasting key (it proves who it is) and its key for this call only. */
    static byte[] sessionKey(byte[] lasting, byte[] once, byte[]... said) throws Exception {
        byte[] all = new byte[0];
        for (byte[] s : said) all = join(all, s);
        return hmac(MessageDigest.getInstance("SHA-256").digest(join(lasting, once)), all);
    }

    static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    static byte[] join(byte[] a, byte[] b) {
        return ByteBuffer.allocate(a.length + b.length).put(a).put(b).array();
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    static byte[] unhex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
