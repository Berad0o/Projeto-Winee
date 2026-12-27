package com.winee.brain;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.provider.Settings;

/**
 * Looks in every five minutes, woken by Android even if the app is gone, and
 * opens Winee again when she stopped hearing. It goes through the screen because
 * Android only gives the microphone to a service started from something visible;
 * opening the screen from here needs "Aparecer sobre outros apps".
 */
public class Alive extends BroadcastReceiver {
    static final String AUTO = "auto";
    private static final long EVERY = 5 * 60_000, DEAF = 3 * 60_000;

    /** When real sound last came from the microphone (elapsedRealtime). */
    static volatile long beat;

    @Override public void onReceive(Context c, Intent i) {
        schedule(c, EVERY);
        boolean gone = BrainService.current == null;
        if (!gone && SystemClock.elapsedRealtime() - beat < DEAF) return;
        // A call has the microphone: not deaf, only waiting.
        if (c.getSystemService(AudioManager.class).getMode() != AudioManager.MODE_NORMAL) return;
        if (!Settings.canDrawOverlays(c)) return;
        Log.add(gone ? "Eu tinha fechado; abrindo de novo." : "O microfone parou de responder; reiniciando.");
        if (!gone) c.stopService(new Intent(c, BrainService.class));
        open(c);
    }

    static void open(Context c) {
        c.startActivity(new Intent(c, MainActivity.class).putExtra(AUTO, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    static void schedule(Context c, long in) {
        c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + in, PendingIntent.getBroadcast(c, 3,
                        new Intent(c, Alive.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    }

    /** After a crash, back in seconds; if it keeps crashing, only at the usual pace. */
    static void afterCrash(Context c) {
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        if (before instanceof Handler) return;
        Thread.setDefaultUncaughtExceptionHandler(new Handler(c.getApplicationContext(), before));
    }

    private static final class Handler implements Thread.UncaughtExceptionHandler {
        private final Context c;
        private final Thread.UncaughtExceptionHandler next;
        Handler(Context c, Thread.UncaughtExceptionHandler next) { this.c = c; this.next = next; }

        @Override public void uncaughtException(Thread t, Throwable e) {
            try {
                android.content.SharedPreferences p = c.getSharedPreferences("alive", Context.MODE_PRIVATE);
                long now = System.currentTimeMillis(), last = p.getLong("crash", 0);
                p.edit().putLong("crash", now).commit();
                schedule(c, Math.abs(now - last) < 10 * 60_000 ? EVERY : 5000);
            } catch (Throwable ignored) { }
            if (next != null) next.uncaughtException(t, e);
        }
    }
}
