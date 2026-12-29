package com.winee.app;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** The microphone and the speaker, while the app is on the screen and never after. */
final class Voice {
    private static final int RATE = 16000, BLOCK = 1600, OUT = 24000;
    private static final long TAIL = 700;                // the room still carries her voice

    interface Over { void hear(short[] mic, short[] played); }

    private final Consumer<short[]> sound, command;
    private final Over over;
    private final Echo echo = new Echo();                 // here only lines up what is heard with what is playing
    private volatile AudioTrack track;
    private final Consumer<String> trouble;
    private final Ears ears = new Ears();
    private final ArrayDeque<short[]> before = new ArrayDeque<>();     // the half second before a sentence was noticed
    private final LinkedBlockingQueue<byte[]> out = new LinkedBlockingQueue<>();
    private volatile boolean running = true, flush;
    /** Sentences are for her; and a conversation is open at the brain. */
    volatile boolean on, live;
    /** With `on` false: the brain is there to hear "Winee Ative". */
    volatile boolean waiting;
    volatile long playEnd;

    Voice(Consumer<short[]> sound, Consumer<short[]> command, Over over, Consumer<String> trouble) {
        this.sound = sound;
        this.command = command;
        this.over = over;
        this.trouble = trouble;
        new Thread(this::listen, "Mic").start();
        new Thread(this::play, "Speaker").start();
    }

    void close() { running = false; hush(); }

    boolean speaking() { return System.currentTimeMillis() < playEnd; }

    void say(byte[] pcm) {
        playEnd = Math.max(System.currentTimeMillis() + 150, playEnd) + pcm.length / 48;
        out.add(pcm);
    }

    /** Switched by voice: a short sound says so, and it is not taken for someone speaking. */
    void beep(boolean on) {
        playEnd = Math.max(playEnd, System.currentTimeMillis() + 400);
        android.media.ToneGenerator t = new android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70);
        t.startTone(on ? android.media.ToneGenerator.TONE_PROP_ACK : android.media.ToneGenerator.TONE_PROP_NACK, 300);
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(t::release, 600);
    }

    void hush() {
        out.clear();
        playEnd = System.currentTimeMillis() - TAIL + 300;    // only what the speaker still holds is left in the room
        flush = true;
        out.add(new byte[0]);                             // wakes the speaker's thread, which empties it
    }

    @SuppressLint("MissingPermission")
    private void listen() {
        while (running) {
            AudioRecord rec = null;
            try {
                int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, BLOCK * 8));
                rec.startRecording();
                if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("microfone ocupado");
                long frames = 0;
                while (running) {
                    short[] b = new short[BLOCK];
                    for (int n = 0; n < BLOCK; ) {
                        int k = rec.read(b, n, BLOCK - n);
                        if (k <= 0) throw new IOException("o microfone parou");
                        n += k;
                    }
                    block(b, System.currentTimeMillis() < playEnd + TAIL ? echo.position(rec, frames, BLOCK, track) : -1);
                    frames += BLOCK;
                }
            } catch (Exception e) {
                if (running) trouble.accept(String.valueOf(e.getMessage()));
                try { Thread.sleep(3000); } catch (InterruptedException ignored) { }
            } finally { if (rec != null) rec.release(); }
        }
    }

    private void block(short[] b, double at) {
        long now = System.currentTimeMillis();
        if (now < playEnd + TAIL) {
            ears.reset();
            before.clear();
            if (now < playEnd + 300) over.hear(b, echo.reference(at, b.length));      // with the microphone off too, like the button
            return;
        }
        if (!on && !waiting) { ears.reset(); ears.learn(b); before.clear(); return; }
        Ears.Verdict v = ears.hear(b, () -> false);
        if (v == Ears.Verdict.HOLD) return;
        List<short[]> all = ears.take();
        if (!on) {
            if (v == Ears.Verdict.START) { for (short[] s : before) command.accept(s); before.clear(); }
            for (short[] s : all) {
                if (v != Ears.Verdict.ROOM) command.accept(s);
                else { before.addLast(s); if (before.size() > 5) before.removeFirst(); }
            }
            return;
        }
        if (!live && v == Ears.Verdict.START) {
            live = true;
            for (short[] s : before) sound.accept(s);
            before.clear();
        }
        for (short[] s : all) {
            if (live) sound.accept(s);
            else { before.addLast(s); if (before.size() > 5) before.removeFirst(); }
        }
    }

    private void play() {
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(OUT).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(OUT / 2).build();
        t.play();
        track = t;
        try {
            byte[] next = null;
            while (running) {
                byte[] b = next != null ? next : out.poll(1, TimeUnit.SECONDS);
                next = null;
                if (b == null) continue;
                empty(t);
                for (int i = 0; i < b.length && !flush; i += 960) {
                    int n = Math.min(960, b.length - i);
                    echo.played(b, i, n);
                    t.write(b, i, n);
                }
                if (empty(t)) continue;
                next = out.poll(120, TimeUnit.MILLISECONDS);
                if (next == null) {                        // pushes the last piece out of the buffer
                    echo.played(new byte[OUT / 5], 0, OUT / 5);
                    t.write(new byte[OUT / 5], 0, OUT / 5);
                }
            }
        } catch (InterruptedException ignored) {
        } finally { track = null; t.release(); }
    }

    private boolean empty(AudioTrack t) {
        if (!flush) return false;
        flush = false;
        t.pause();
        t.flush();
        echo.flushed();
        t.play();
        return true;
    }
}
