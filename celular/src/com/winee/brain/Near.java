package com.winee.brain;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/** The guest app that this one carries, passed on by voice or by touch (see Pass). */
final class Near {
    static volatile boolean ask;                          // the screen must ask for the permission

    static String run(BrainService brain, String action, String name) {
        BluetoothAdapter bt = Pass.adapter(brain);
        if (bt == null) return "failed: este celular não tem Bluetooth";
        if (!Pass.allowed(brain)) {
            ask = true;
            Runnable r = BrainService.onState;
            if (r != null) r.run();
            return "failed: falta permitir o Bluetooth; peça para ele tocar em Permitir na tela do Cérebro e pedir de novo";
        }
        if (!bt.isEnabled()) return "failed: o Bluetooth do Cérebro está desligado; peça para ele ligar";
        List<BluetoothDevice> phones = Pass.phones(bt);
        if (phones.isEmpty()) return "failed: nenhum celular pareado. Os dois precisam ser pareados antes, uma vez só: "
                + "Configurações, Bluetooth, nos dois celulares, e aceitar o código";
        if (action.equals("procurar")) return "ok: " + Pass.list(phones);
        if (!action.matches("instalar|atualizar")) return "failed: action é procurar, instalar ou atualizar";
        BluetoothDevice to = Pass.choose(phones, name);
        if (to == null) return "failed: pergunte em qual celular. " + Pass.list(phones);
        if (!Pass.android(to)) return "failed: " + Pass.name(to) + " não parece ser Android; a Winee só funciona em Android 8 ou mais novo";
        return send(brain, to, action.equals("atualizar"), true);
    }

    /** aloud: it was asked by voice, and she says how it ended; by touch, only the screen does. */
    static String send(BrainService brain, BluetoothDevice to, boolean update, boolean aloud) {
        File apk = apk(brain);
        PackageInfo info = apk == null ? null : brain.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        if (info == null) return "failed: este Cérebro foi montado sem o aplicativo dos outros celulares";
        String name = Pass.name(to);
        boolean going = Pass.send(to, update, apk, info.getLongVersionCode(), info.versionName, brain.profiles.owner(), told -> {
            Log.add("Bluetooth, " + name + ": " + told + ".");
            if (aloud) brain.type("(Aviso do aplicativo sobre o envio da Winee para o celular " + name + ". Conte em uma ou duas frases: " + told + ".)");
        });
        if (!going) return "failed: ainda estou enviando para outro celular";
        return "ok: começando a " + (update ? "atualizar" : "enviar para") + " " + name + ", versão " + info.versionName + ". AINDA NÃO terminou: diga só que está "
                + "enviando e que a pessoa precisa aceitar na tela do celular dela; o aplicativo avisa você quando acabar";
    }

    private static File apk(Context c) {
        File f = new File(c.getCacheDir(), "Winee-Celular.apk");
        try (InputStream in = c.getAssets().open("Winee-Celular.apk"); OutputStream out = new FileOutputStream(f)) {
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            return f;
        } catch (IOException e) { return null; }
    }
}
