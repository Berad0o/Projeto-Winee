package com.winee.brain;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** What Reminders needs from this app; the guest app has its own. */
final class Ring {
    private static final String CHANNEL = "lembretes";

    static SharedPreferences prefs(Context c) { return Store.get(c).prefs; }

    static String fold(String s) { return Store.fold(s); }

    static void log(String s) { Log.add(s); }

    static void changed() { Runnable r = BrainService.onState; if (r != null) r.run(); }

    /** The notification always; the voice when she is up, and she comes back up when she is not. */
    static void announce(Context c, JSONObject r) {
        boolean timer = r.optLong("length") > 0;
        boolean late = System.currentTimeMillis() - r.optLong("at") > 10 * 60_000;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Lembretes e timers", NotificationManager.IMPORTANCE_HIGH));
        nm.notify(100 + r.optInt("id"), new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mic)
                .setContentTitle(timer ? "O tempo acabou" : "Lembrete").setContentText(Reminders.name(r)).setAutoCancel(true)
                .setCategory(Notification.CATEGORY_ALARM).setWhen(r.optLong("at")).setShowWhen(true)
                .setContentIntent(PendingIntent.getActivity(c, 4, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE)).build());
        Log.add((timer ? "Timer: " : "Lembrete: ") + Reminders.name(r));
        String say = (timer ? r.optString("text").isEmpty() ? "O tempo acabou: " + Reminders.name(r) : "O tempo acabou: " + r.optString("text")
                : "Lembrete: " + Reminders.name(r)) + (late ? ". Era para as " + Reminders.when(r.optLong("at")) : "") + ".";
        BrainService b = BrainService.current;
        if (b != null) b.remind(say); else Alive.schedule(c, 3000);
    }
}
