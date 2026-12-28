package com.winee.brain;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Android does not let an app open the microphone by itself after a restart,
 *  so the screen opens, or, without that permission, the phone asks for the one tap it takes. */
public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        Alive.schedule(c, 60_000);
        Reminders.arm(c);
        if (android.provider.Settings.canDrawOverlays(c)) { Alive.open(c); return; }
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("ligar", "Celular reiniciado",
                NotificationManager.IMPORTANCE_HIGH));
        nm.notify(2, new Notification.Builder(c, "ligar").setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("Toque para ligar a Winee")
                .setContentText("O celular reiniciou e ela ainda não está ouvindo.").setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 2, new Intent(c, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE)).build());
    }
}
