package com.winee.brain;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** The last lines of what happened, for the screen and for adb logcat. */
final class Log {
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();
    static volatile Runnable listener;

    static void add(String s) {
        android.util.Log.i("Winee", s);
        synchronized (LINES) {
            LINES.addLast(new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date()) + "  " + s);
            while (LINES.size() > 60) LINES.removeFirst();
        }
        Runnable r = listener;
        if (r != null) r.run();
    }

    static String text() {
        synchronized (LINES) { return String.join("\n", LINES); }
    }
}
