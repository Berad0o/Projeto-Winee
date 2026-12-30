package com.winee.brain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Tells sentences from the room's own noise, and settles once per sentence
 * whether it is ours or the PC's. Fed 100 ms at a time while the microphone is on.
 */
final class Ears {
    enum Verdict {
        /** Nobody is speaking: goes along, if a conversation is open. */ ROOM,
        /** Maybe a sentence: kept until it is settled. */ HOLD,
        /** A sentence of ours begins. */ START,
        OURS,
        /** The PC answers this one. */ THEIRS
    }

    static final int DECIDE = 3;                         // blocks heard before settling
    private static final int END = 12;                   // quiet blocks that end a sentence
    private static final double QUIETEST = 60, ABOVE = 2.2;

    private final double[] room = new double[100];       // levels of the last ten seconds
    private int count;
    private final List<short[]> held = new ArrayList<>();
    private Verdict now = Verdict.ROOM;
    private int voiced, quiet;

    /** Our own voice was playing, or the microphone was off: nothing is under way. */
    void reset() {
        held.clear();
        now = Verdict.ROOM;
    }

    /** The microphone is off: only learn how loud the room is. */
    void learn(short[] b) { loud(b); }

    /** `theirs` is asked at most once per sentence and may take a moment. */
    Verdict hear(short[] b, BooleanSupplier theirs) {
        boolean voice = loud(b);
        held.add(b);
        switch (now) {
            case OURS:
            case THEIRS:
                quiet = voice ? 0 : quiet + 1;
                Verdict was = now;
                if (quiet >= END) now = Verdict.ROOM;
                return was;
            case ROOM:
                if (!voice) return Verdict.ROOM;
                now = Verdict.HOLD;
                voiced = 1;
                return Verdict.HOLD;
            default:
                if (voice) voiced++;
                if (held.size() < DECIDE) return Verdict.HOLD;
                if (voiced < 2) { now = Verdict.ROOM; return Verdict.ROOM; }
                quiet = voice ? 0 : 1;
                now = theirs.getAsBoolean() ? Verdict.THEIRS : Verdict.OURS;
                return now == Verdict.OURS ? Verdict.START : Verdict.THEIRS;
        }
    }

    /** How loud the room is by itself, lately. */
    double room() {
        double[] sorted = Arrays.copyOf(room, Math.min(count, room.length));
        Arrays.sort(sorted);
        return sorted.length == 0 ? 100 : sorted[sorted.length / 5];
    }

    /** What was kept, oldest first, ending with the block just heard. */
    List<short[]> take() {
        List<short[]> all = new ArrayList<>(held);
        held.clear();
        return all;
    }

    private boolean loud(short[] b) {
        double sum = 0;
        for (short s : b) sum += (double) s * s;
        double level = Math.sqrt(sum / b.length);
        room[count++ % room.length] = level;
        double[] sorted = Arrays.copyOf(room, Math.min(count, room.length));
        Arrays.sort(sorted);
        return level > Math.max(QUIETEST, sorted[sorted.length / 5] * ABOVE);
    }
}
