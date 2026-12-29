package com.winee.brain;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The guest app, handed to another person's phone over Bluetooth. The first time it
 * goes as any file does, and that person accepts and installs it; a Winee already
 * there, open, takes an update directly. Android asks them both times: nothing is
 * ever installed on somebody's phone without their yes.
 */
final class Near {
    static final UUID PUSH = UUID.fromString("00001105-0000-1000-8000-00805f9b34fb");      // what phones receive files with
    static final UUID WINEE = UUID.fromString("5b0d7c1e-3f52-4a86-9d2b-77696e656501");     // Updates, in the guest app
    static volatile boolean ask;                          // the screen must ask for the permission
    private static final AtomicBoolean busy = new AtomicBoolean();

    /** An answer meant to be told, not an accident. */
    static final class Told extends IOException { Told(String s) { super(s); } }

    static String run(BrainService brain, String action, String name) throws Exception {
        BluetoothAdapter bt = brain.getSystemService(BluetoothManager.class).getAdapter();
        if (bt == null) return "failed: este celular não tem Bluetooth";
        if (Build.VERSION.SDK_INT >= 31 && brain.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            ask = true;
            Runnable r = BrainService.onState;
            if (r != null) r.run();
            return "failed: falta permitir o Bluetooth; peça para ele tocar em Permitir na tela do Cérebro e pedir de novo";
        }
        if (!bt.isEnabled()) return "failed: o Bluetooth do Cérebro está desligado; peça para ele ligar";
        List<BluetoothDevice> phones = new ArrayList<>();
        for (BluetoothDevice d : bt.getBondedDevices()) {
            BluetoothClass c = d.getBluetoothClass();
            if (c != null && c.getMajorDeviceClass() == BluetoothClass.Device.Major.PHONE) phones.add(d);
        }
        if (phones.isEmpty()) return "failed: nenhum celular pareado. Os dois precisam ser pareados antes, uma vez só: "
                + "Configurações, Bluetooth, nos dois celulares, e aceitar o código";
        if (action.equals("procurar")) return "ok: " + list(phones);
        if (!action.matches("instalar|atualizar")) return "failed: action é procurar, instalar ou atualizar";
        BluetoothDevice to = choose(phones, name);
        if (to == null) return "failed: pergunte em qual celular. " + list(phones);
        if (!android(to)) return "failed: " + name(to) + " não parece ser Android; a Winee só funciona em Android 8 ou mais novo";
        File apk = apk(brain);
        PackageInfo info = apk == null ? null : brain.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        if (info == null) return "failed: este Cérebro foi montado sem o aplicativo dos outros celulares";
        if (!busy.compareAndSet(false, true)) return "failed: ainda estou enviando para outro celular";
        boolean update = action.equals("atualizar");
        new Thread(() -> {
            String told;
            try { told = update ? update(to, apk, info, brain) : install(to, apk); }
            catch (Told e) { told = "não deu certo: " + e.getMessage(); }
            catch (Exception e) {
                android.util.Log.i("Winee", "bluetooth: " + e);
                told = "não deu certo: " + (update ? "a Winee de lá não respondeu. Ela precisa estar aberta na tela, com o botão Receber versão nova já permitido, e os "
                        + "celulares perto um do outro. Se a de lá for anterior à 0.3.0, é preciso instalar de novo por cima"
                        : "não consegui falar com ele. O Bluetooth de lá precisa estar ligado, e os celulares perto um do outro");
            } finally { busy.set(false); }
            Log.add("Bluetooth, " + name(to) + ": " + told + ".");
            brain.type("(Aviso do aplicativo sobre o envio da Winee para o celular " + name(to) + ". Conte em uma ou duas frases: " + told + ".)");
        }, "Near").start();
        return "ok: começando a " + (update ? "atualizar" : "enviar para") + " " + name(to) + ", versão " + info.versionName + ". AINDA NÃO terminou: diga só que está "
                + "enviando e que a pessoa precisa aceitar na tela do celular dela; o aplicativo avisa você quando acabar";
    }

    private static String list(List<BluetoothDevice> phones) {
        StringBuilder b = new StringBuilder("celulares pareados: ");
        for (BluetoothDevice d : phones) b.append(b.toString().endsWith(": ") ? "" : "; ").append(name(d))
                .append(android(d) ? "" : " (não parece Android)").append(connected(d) ? " (conectado agora)" : "");
        return b.append(". Se ele está ligado e perto, só dá para saber ao enviar").toString();
    }

    /** The one named; without a name, the only one there is or the only one connected. */
    private static BluetoothDevice choose(List<BluetoothDevice> all, String said) {
        List<BluetoothDevice> fit = new ArrayList<>();
        String s = Store.fold(said).trim();
        if (!s.isEmpty()) {
            for (BluetoothDevice d : all) if (Store.fold(name(d)).equals(s)) return d;
            for (BluetoothDevice d : all) if (Store.fold(name(d)).contains(s)) fit.add(d);
        } else {
            for (BluetoothDevice d : all) if (connected(d)) fit.add(d);
            if (fit.isEmpty()) fit = all;
        }
        return fit.size() == 1 ? fit.get(0) : null;
    }

    private static String name(BluetoothDevice d) {
        String n = d.getName();
        return n == null ? "sem nome" : n.replaceAll("[\\p{Cntrl}()\"]", " ").trim();           // it was written on the other phone
    }

    /** iPhones do not take files this way. Not known yet counts as yes: sending will tell. */
    private static boolean android(BluetoothDevice d) {
        ParcelUuid[] all = d.getUuids();
        if (all == null || all.length == 0) return true;
        for (ParcelUuid u : all) if (u.getUuid().equals(PUSH)) return true;
        return false;
    }

    private static boolean connected(BluetoothDevice d) {
        try { return Boolean.TRUE.equals(BluetoothDevice.class.getMethod("isConnected").invoke(d)); }
        catch (ReflectiveOperationException e) { return false; }
    }

    private static File apk(Context c) {
        File f = new File(c.getCacheDir(), "Winee-Celular.apk");
        try (InputStream in = c.getAssets().open("Winee-Celular.apk"); OutputStream out = new FileOutputStream(f)) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return f;
        } catch (IOException e) { return null; }
    }

    private interface Job { String run(InputStream in, OutputStream out) throws Exception; }

    /** Bluetooth reads have no time limit of their own: past it the connection is closed under them. */
    private static String with(BluetoothDevice d, UUID service, Job job) throws Exception {
        BluetoothSocket s = d.createRfcommSocketToServiceRecord(service);
        Thread limit = new Thread(() -> {
            try { Thread.sleep(180_000); s.close(); } catch (InterruptedException | IOException ignored) { }
        }, "NearLimit");
        limit.start();
        try {
            s.connect();
            return job.run(s.getInputStream(), s.getOutputStream());
        } finally {
            limit.interrupt();
            try { s.close(); } catch (IOException ignored) { }
        }
    }

    private static String install(BluetoothDevice to, File apk) throws Exception {
        return with(to, PUSH, (in, out) -> {
            push(in, out, "Winee-Celular.apk", apk);
            return "o arquivo chegou. Agora a pessoa abre o Winee-Celular.apk pela notificação ou nos arquivos recebidos, permite a instalação e toca em "
                    + "Instalar. Depois é só abrir a Winee no mesmo Wi-Fi do Cérebro";
        });
    }

    private static String update(BluetoothDevice to, File apk, PackageInfo info, BrainService brain) throws Exception {
        return with(to, WINEE, (in, out) -> deliver(in, out, apk, info.getLongVersionCode(), info.versionName, brain.profiles.owner()));
    }

    // ── a Winee on the other side (Updates.receive) ─────────────────────────

    static String deliver(InputStream in, OutputStream raw, File apk, long code, String version, String owner) throws Exception {
        DataInputStream d = new DataInputStream(in);
        DataOutputStream out = new DataOutputStream(raw);
        JSONObject hers = new JSONObject(d.readUTF());
        String there = hers.optString("version").replaceAll("[^\\d.]", "");
        if (hers.optLong("code") >= code) throw new Told("ela já está atualizada, na versão " + there);
        out.writeUTF(new JSONObject().put("size", apk.length()).put("version", version).put("owner", owner).toString());
        out.flush();
        if (!d.readUTF().equals("sim")) throw new Told("a pessoa não aceitou a atualização");
        try (InputStream f = new FileInputStream(apk)) {
            byte[] b = new byte[8192];
            for (int n; (n = f.read(b)) > 0; ) out.write(b, 0, n);
        }
        out.flush();
        if (!d.readUTF().equals("ok")) throw new Told("o arquivo chegou com defeito e foi recusado");
        return "a versão " + version + " chegou, no lugar da " + there + ". Falta a pessoa confirmar a atualização que o Android mostrou na tela dela";
    }

    // ── any other phone: OBEX Object Push, the way every file goes ──────────

    static void push(InputStream in, OutputStream out, String name, File file) throws IOException {
        DataInputStream d = new DataInputStream(in);
        out.write(new byte[]{(byte) 0x80, 0, 7, 0x10, 0, 0x20, 0});          // connect; we take packets of up to 8 KB
        out.flush();
        byte[] hello = answer(d, 0xA0);
        int room = Math.min(hello.length < 4 ? 255 : (hello[2] & 255) << 8 | hello[3] & 255, 32_000);
        if (room < 255) room = 255;

        ByteArrayOutputStream h = new ByteArrayOutputStream();
        header(h, 0x01, (name + "\0").getBytes(StandardCharsets.UTF_16BE));
        header(h, 0x42, "application/vnd.android.package-archive\0".getBytes(StandardCharsets.US_ASCII));
        long size = file.length();
        h.write(new byte[]{(byte) 0xC3, (byte) (size >> 24), (byte) (size >> 16), (byte) (size >> 8), (byte) size});
        packet(out, 0x02, h.toByteArray());
        answer(d, 0x90);                                                     // here the person is asked, and may take a while
        try (InputStream f = new FileInputStream(file)) {
            byte[] b = new byte[room - 6];
            long left = size;
            while (left > 0) {
                int n = f.read(b, 0, (int) Math.min(b.length, left));
                if (n < 0) throw new IOException("arquivo cortado");
                left -= n;
                h.reset();
                header(h, left == 0 ? 0x49 : 0x48, java.util.Arrays.copyOf(b, n));
                packet(out, left == 0 ? 0x82 : 0x02, h.toByteArray());
                answer(d, left == 0 ? 0xA0 : 0x90);
            }
        }
        out.write(new byte[]{(byte) 0x81, 0, 3});
        out.flush();
    }

    private static void header(ByteArrayOutputStream h, int id, byte[] value) {
        int n = value.length + 3;
        h.write(id);
        h.write(n >> 8);
        h.write(n);
        h.write(value, 0, value.length);
    }

    private static void packet(OutputStream out, int code, byte[] headers) throws IOException {
        byte[] p = new byte[headers.length + 3];
        p[0] = (byte) code;
        p[1] = (byte) (p.length >> 8);
        p[2] = (byte) p.length;
        System.arraycopy(headers, 0, p, 3, headers.length);
        out.write(p);
        out.flush();
    }

    private static byte[] answer(DataInputStream d, int wanted) throws IOException {
        int code = d.readUnsignedByte();
        byte[] rest = new byte[Math.max(0, d.readUnsignedShort() - 3)];
        d.readFully(rest);
        if (code == wanted) return rest;
        if (code == 0xCF) throw new Told("esse modelo de celular não aceita aplicativos por Bluetooth. Mande o Winee-Celular.apk pelo Quick Share");
        if (code == 0xC3 || code == 0xC1 || code == 0xC6) throw new Told("a pessoa não aceitou o arquivo, ou demorou para aceitar");
        throw new IOException("resposta " + Integer.toHexString(code));
    }
}
