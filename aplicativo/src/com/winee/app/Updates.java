package com.winee.app;

import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;

/**
 * A newer version of this app, from a paired phone (the brain or any other with it), while this one is on the screen.
 * Only this same app, newer and signed with the same key, is ever offered to Android,
 * and the person says yes twice: here, before it comes, and to Android.
 */
final class Updates {
    private static final long MOST = 50_000_000;

    interface Screen {
        /** Asks the person; waits for the answer. */
        boolean accepts(String question) throws InterruptedException;
        void line(String s);
    }

    private final Context context;
    private final Screen screen;
    private volatile boolean running = true;
    private volatile BluetoothServerSocket server;
    private volatile BluetoothSocket talking;

    Updates(Context c, Screen s) {
        context = c;
        screen = s;
        new Thread(this::loop, "Updates").start();
    }

    static boolean allowed(Context c) { return Pass.allowed(c); }

    void close() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { if (talking != null) talking.close(); } catch (IOException ignored) { }
    }

    private void loop() {
        BluetoothManager m = context.getSystemService(BluetoothManager.class);
        BluetoothAdapter bt = m == null ? null : m.getAdapter();
        while (running && bt != null) {
            try {
                if (!allowed(context) || !bt.isEnabled()) { Thread.sleep(3000); continue; }
                server = bt.listenUsingRfcommWithServiceRecord("Winee", Pass.WINEE);
                if (!running) { server.close(); return; }
                try (BluetoothSocket s = server.accept()) {
                    server.close();
                    talking = s;
                    PackageInfo me = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                    File f = receive(s.getInputStream(), s.getOutputStream(), new File(context.getCacheDir(), "nova.apk"),
                            code(me), me.versionName, screen, x -> ours(context, x));
                    if (f == null) continue;
                    if (!context.getPackageManager().canRequestPackageInstalls()) screen.line("Na primeira vez, o Android pede para permitir que a Winee instale "
                            + "atualizações: toque em Configurações, ligue a permissão, volte e toque em Instalar.");
                    install(context, f);
                } finally { talking = null; }
            } catch (InterruptedException e) { return; }
            catch (Exception e) {
                if (!running) return;
                android.util.Log.i("WineeApp", "atualização: " + e);
                try { Thread.sleep(2000); } catch (InterruptedException x) { return; }
            }
        }
    }

    interface Check { boolean ok(File f) throws Exception; }

    /** The other half of Pass.deliver. Null when there is nothing to install. */
    static File receive(InputStream in, OutputStream raw, File to, long code, String version, Screen screen, Check check) throws Exception {
        DataInputStream d = new DataInputStream(in);
        DataOutputStream out = new DataOutputStream(raw);
        out.writeUTF(new JSONObject().put("code", code).put("version", version).toString());
        out.flush();
        JSONObject offer = new JSONObject(d.readUTF());
        long left = offer.getLong("size");
        String wanted = offer.optString("version").replaceAll("[^\\d.]", ""), owner = offer.optString("owner").replaceAll("[\\p{Cntrl}]", " ");
        if (left <= 0 || left > MOST) throw new IOException("tamanho " + left);
        boolean yes = screen.accepts((owner.isEmpty() ? "A central" : owner.length() > 40 ? owner.substring(0, 40) : owner) + " quer passar a versão " + wanted + " da Winee para "
                + "este celular, no lugar da " + version + ". O Android ainda pode pedir a sua confirmação.");
        out.writeUTF(yes ? "sim" : "nao");
        out.flush();
        if (!yes) return null;
        screen.line("Recebendo a atualização...");
        try (OutputStream f = new FileOutputStream(to)) {
            byte[] b = new byte[8192];
            while (left > 0) {
                int n = d.read(b, 0, (int) Math.min(b.length, left));
                if (n < 0) throw new IOException("a transferência parou no meio");
                f.write(b, 0, n);
                left -= n;
            }
        }
        boolean good = check.ok(to);
        out.writeUTF(good ? "ok" : "nao");
        out.flush();
        if (good) return to;
        to.delete();
        screen.line("O arquivo recebido não é uma versão mais nova e verdadeira da Winee. Não instalei nada.");
        return null;
    }

    @SuppressWarnings("deprecation")
    static long code(PackageInfo p) { return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode; }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo p) {
        if (Build.VERSION.SDK_INT < 28) return p.signatures;
        return p.signingInfo == null ? null : p.signingInfo.getApkContentsSigners();
    }

    @SuppressWarnings("deprecation")
    static boolean ours(Context context, File f) throws Exception {
        PackageManager pm = context.getPackageManager();
        int with = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo it = pm.getPackageArchiveInfo(f.getPath(), with), me = pm.getPackageInfo(context.getPackageName(), with);
        if (it == null || !me.packageName.equals(it.packageName) || code(it) <= code(me)) return false;
        Signature[] a = signers(it), b = signers(me);
        return a != null && b != null && a.length > 0 && new HashSet<>(Arrays.asList(a)).equals(new HashSet<>(Arrays.asList(b)));
    }

    /** Android asks, unless it takes the person's yes to us as enough (from 12 on, and only for an app updating itself). */
    static void install(Context context, File f) throws IOException {
        PackageInstaller all = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(context.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = all.createSession(p);
        try (PackageInstaller.Session s = all.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("winee", 0, f.length())) {
                byte[] b = new byte[16384];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                s.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(context, id, new Intent(context, Result.class), flags).getIntentSender());
        } finally { f.delete(); }
    }

    /** Android's own question, or how it ended. Not exported: only Android answers here. */
    public static final class Result extends BroadcastReceiver {
        static volatile Screen screen;

        @Override public void onReceive(Context c, Intent i) {
            int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            Screen s = screen;
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else if (status != PackageInstaller.STATUS_SUCCESS && s != null)
                s.line(status == PackageInstaller.STATUS_FAILURE_ABORTED ? "Atualização cancelada." : "O Android não instalou a atualização.");
        }
    }
}
