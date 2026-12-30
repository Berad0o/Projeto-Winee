package com.winee.brain;

/** What changed in each version of the guest app: a line with the version, then its lines. The newest comes first. */
final class News {
    /** Newer than `after`, up to `last`; an empty `after` means only `last` itself. */
    static String between(String all, String after, String last) {
        StringBuilder b = new StringBuilder();
        boolean in = false;
        for (String l : all.replace("\r", "").split("\n")) {
            if (l.matches("\\d+(\\.\\d+)+")) {
                in = after.isEmpty() ? l.equals(last) : compare(l, after) > 0 && compare(l, last) <= 0;
                if (in && !after.isEmpty() && !l.equals(last)) b.append("\nVersão ").append(l).append(":\n");
            } else if (in && !l.trim().isEmpty()) b.append(l.trim()).append('\n');
        }
        return b.toString().trim();
    }

    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = (i < x.length ? Integer.parseInt(x[i]) : 0) - (i < y.length ? Integer.parseInt(y[i]) : 0);
            if (d != 0) return d;
        }
        return 0;
    }
}
