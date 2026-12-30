package com.winee.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;

import org.json.JSONObject;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * How a reminder rings here: this phone's own alarm sound, with the app closed and away
 * from the brain too. Alarms and timers go on until "Parar", for two minutes at most.
 */
public class Ring extends BroadcastReceiver {
    private static final String LOUD = "alarmes", SOFT = "lembretes", STOP = "com.winee.app.PARAR";
    static volatile Consumer<String> screen;             // the open app's log

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("winee", Context.MODE_PRIVATE); }

    static String fold(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{Mn}+", "").toLowerCase(Locale.ROOT);
    }

    static void log(String s) { android.util.Log.i("WineeApp", s); }

    static void changed() { }

    /** The button on the notification; and after a restart or an update, when Android forgot the alarms. */
    @Override public void onReceive(Context c, Intent i) {
        if (STOP.equals(i.getAction())) c.getSystemService(NotificationManager.class).cancel(i.getIntExtra("id", 0));
        else {
            Reminders.arm(c);
            if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) updated(c);
        }
    }

    /** Updating closes the app: this is the way back to it, and to what changed. */
    private static void updated(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(SOFT, "Lembretes", NotificationManager.IMPORTANCE_HIGH));
        String v;
        try { v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException e) { return; }
        if (allowed(c) && !v.equals(prefs(c).getString("seen", ""))) m.notify(99, new Notification.Builder(c, SOFT).setSmallIcon(R.drawable.ic_mic).setAutoCancel(true)
                .setContentTitle("Winee atualizada").setContentText("Versão " + v + ". Toque para ver o que mudou.")
                .setContentIntent(PendingIntent.getActivity(c, 5, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
    }

    static boolean allowed(Context c) { return c.getSystemService(NotificationManager.class).areNotificationsEnabled(); }

    static void hush(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification n : m.getActiveNotifications())
            if ((n.getNotification().flags & Notification.FLAG_INSISTENT) != 0) m.cancel(n.getId());
    }

    static void announce(Context c, JSONObject r) {
        boolean timer = r.optLong("length") > 0, loud = timer && r.optString("text").isEmpty() || r.optString("kind").matches("alarme|timer");
        boolean late = System.currentTimeMillis() - r.optLong("at") > 10 * 60_000;
        int id = 100 + r.optInt("id");
        String title = loud && !timer ? "Alarme" : timer ? "O tempo acabou" : "Lembrete";
        String text = Reminders.name(r) + (late ? " (era para " + Reminders.when(r.optLong("at")) + ")" : "");
        NotificationManager m = c.getSystemService(NotificationManager.class);
        NotificationChannel a = new NotificationChannel(LOUD, "Alarmes e timers", NotificationManager.IMPORTANCE_HIGH);
        a.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        a.enableVibration(true);
        m.createNotificationChannel(a);
        m.createNotificationChannel(new NotificationChannel(SOFT, "Lembretes", NotificationManager.IMPORTANCE_HIGH));
        Notification.Builder b = new Notification.Builder(c, loud ? LOUD : SOFT).setSmallIcon(R.drawable.ic_mic).setContentTitle(title)
                .setContentText(text).setAutoCancel(true).setCategory(loud ? Notification.CATEGORY_ALARM : Notification.CATEGORY_REMINDER)
                .setWhen(r.optLong("at")).setShowWhen(true).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(PendingIntent.getActivity(c, 4, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        if (loud) b.setTimeoutAfter(120_000).addAction(new Notification.Action.Builder(null, "Parar", PendingIntent.getBroadcast(c, id,
                new Intent(c, Ring.class).setAction(STOP).putExtra("id", id), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build());
        Notification n = b.build();
        if (loud) n.flags |= Notification.FLAG_INSISTENT;
        m.notify(id, n);
        Consumer<String> s = screen;
        if (s != null) s.accept(title + ": " + text + ".");
    }
}
