package com.winee.brain;

import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.AudioTrack;

/**
 * Takes her own voice out of the microphone. What is handed to the speaker is
 * kept, lined up with the microphone by Android's audio clocks, and an adaptive
 * filter (partitioned, in the frequency domain) learns how the speaker sounds
 * from the microphone. What it learned is kept from one answer to the next.
 *
 * The phone's own canceller is not used: it only works in call mode, and that
 * was measured to silence the normal microphone as well.
 */
final class Echo {
    static final int B = 256;
    private static final int P = 8, N = 2 * B, RING = 24000 * 8;
    private static final float STEP = 0.35f;

    // ── what was played, at 24 kHz, by its position in the track ────────────
    private final short[] ring = new short[RING];
    private long written;

    synchronized void played(byte[] pcm, int from, int bytes) {
        for (int i = from; i + 1 < from + bytes; i += 2)
            ring[(int) (written++ % RING)] = (short) ((pcm[i] & 255) | pcm[i + 1] << 8);
    }

    /** The track was emptied: its positions start again. */
    synchronized void flushed() { written = 0; at = -1; java.util.Arrays.fill(ring, (short) 0); }

    /** Where in the track the speaker is at this moment; -1 if unknown. */
    synchronized long now(AudioTrack track) {
        if (!track.getTimestamp(outTs)) return -1;
        return Math.min(written, outTs.framePosition + (System.nanoTime() - outTs.nanoTime) * 24 / 1_000_000);
    }

    synchronized long written() { return written; }

    /** What was handed over from there on, once more. */
    synchronized byte[] again(long from, long to) {
        from = Math.max(Math.max(0, from), to - RING / 4);
        byte[] b = new byte[(int) Math.max(0, to - from) * 2];
        for (int i = 0; i < b.length / 2; i++) {
            short v = ring[(int) ((from + i) % RING)];
            b[2 * i] = (byte) v;
            b[2 * i + 1] = (byte) (v >> 8);
        }
        return b;
    }

    /** What was coming out of the speaker, at 16 kHz, from a position in the track. */
    synchronized short[] reference(double from, int n) {
        short[] r = new short[n];
        if (from < 0) return r;
        for (int i = 0; i < n; i++) {
            double p = from + i * 1.5;
            long k = (long) p;
            if (k + 1 >= written || k < written - RING + 2) continue;
            float f = (float) (p - k);
            r[i] = (short) (ring[(int) (k % RING)] * (1 - f) + ring[(int) ((k + 1) % RING)] * f);
        }
        return r;
    }

    // ── the two clocks ──────────────────────────────────────────────────────
    private final AudioTimestamp in = new AudioTimestamp(), outTs = new AudioTimestamp();
    private double at = -1;                    // where in the track the next microphone block falls

    /** The track position playing when this block (its first sample is number `frame`) was captured; -1 if unknown. */
    synchronized double position(AudioRecord rec, long frame, int n, AudioTrack track) {
        if (rec == null || track == null
                || rec.getTimestamp(in, AudioTimestamp.TIMEBASE_MONOTONIC) != AudioRecord.SUCCESS
                || !track.getTimestamp(outTs)) return at = -1;
        double t = in.nanoTime + (frame - in.framePosition) * 1e9 / 16000;
        double p = outTs.framePosition + (t - outTs.nanoTime) * 24000 / 1e9;
        // The clocks are read with a little jitter; the filter needs steadiness more.
        if (at >= 0 && Math.abs(p - at) < 48) p = at;
        at = p + n * 1.5;
        return p;
    }

    // ── the filter ──────────────────────────────────────────────────────────
    private final float[][] xr = new float[P][N], xi = new float[P][N], hr = new float[P][N], hi = new float[P][N];
    private final float[] power = new float[N], old = new float[B];
    private int head;

    // A small speaker also distorts, and no linear filter can predict that. So each
    // frequency is turned down by how much of the predicted echo usually stays in it.
    private static final float[] WIN = new float[N];
    static { for (int i = 0; i < N; i++) WIN[i] = (float) Math.sin(Math.PI * i / N); }
    private final float[] lastE = new float[B], lastY = new float[B], tail = new float[B],
            smoothE = new float[N], smoothY = new float[N], stays = new float[N];

    /** e: the microphone after the filter, y: the predicted echo; half a step later in `out`. */
    private void turnDown(float[] e, float[] y, int skip, short[] out, int o) {
        float[] er = new float[N], ei = new float[N], yr = new float[N], yi = new float[N];
        for (int i = 0; i < B; i++) {
            er[i] = lastE[i] * WIN[i]; er[B + i] = (lastE[i] = e[i]) * WIN[B + i];
            yr[i] = lastY[i] * WIN[i]; yr[B + i] = (lastY[i] = y[skip + i]) * WIN[B + i];
        }
        fft(er, ei, false);
        fft(yr, yi, false);
        for (int k = 0; k < N; k++) {
            float a = er[k] * er[k] + ei[k] * ei[k], b = yr[k] * yr[k] + yi[k] * yi[k];
            smoothE[k] = 0.5f * (smoothE[k] + a);
            smoothY[k] = 0.5f * (smoothY[k] + b);
            float now = smoothE[k] / (smoothY[k] + 1e3f);
            stays[k] = now < stays[k] ? 0.95f * stays[k] + 0.05f * now : Math.min(1, stays[k] * 1.01f + 1e-6f);
            float g = (float) Math.sqrt(Math.max(0.01f, 1 - 2 * stays[k] * smoothY[k] / (smoothE[k] + 1)));
            er[k] *= g;
            ei[k] *= g;
        }
        fft(er, ei, true);
        for (int i = 0; i < B; i++) {
            float v = er[i] * WIN[i] + tail[i];
            tail[i] = er[B + i] * WIN[B + i];
            out[o + i] = (short) Math.max(-32768, Math.min(32767, v));
        }
    }

    /** The microphone without her. Lengths are multiples of B. */
    short[] clean(short[] mic, short[] ref) {
        short[] out = mic.clone();
        float[] yr = new float[N], yi = new float[N], er = new float[N], ei = new float[N], gr = new float[N], gi = new float[N];
        for (int o = 0; o + B <= mic.length; o += B) {
            head = (head + P - 1) % P;
            float[] r = xr[head], im = xi[head];
            java.util.Arrays.fill(im, 0);
            System.arraycopy(old, 0, r, 0, B);
            for (int i = 0; i < B; i++) r[B + i] = old[i] = ref[o + i];
            fft(r, im, false);
            java.util.Arrays.fill(yr, 0);
            java.util.Arrays.fill(yi, 0);
            float loud = 0;
            for (int k = 0; k < N; k++) {
                float now = 0;
                for (int p = 0; p < P; p++) {
                    int x = (head + p) % P;
                    float a = xr[x][k], b = xi[x][k];
                    yr[k] += a * hr[p][k] - b * hi[p][k];
                    yi[k] += a * hi[p][k] + b * hr[p][k];
                    now += a * a + b * b;
                }
                power[k] = Math.max(now, 0.9f * power[k]);
                loud += now;
            }
            boolean playing = loud >= 1e6f;
            if (playing) fft(yr, yi, true);
            else java.util.Arrays.fill(yr, 0);
            float before = 0, after = 0;
            java.util.Arrays.fill(er, 0);
            java.util.Arrays.fill(ei, 0);
            for (int i = 0; i < B; i++) {
                float m = mic[o + i], e = m - yr[B + i];
                er[B + i] = e;
                before += m * m;
                after += e * e;
            }
            if (!(after < 1e14f)) {                      // it ran away: learn again
                for (int p = 0; p < P; p++) { java.util.Arrays.fill(hr[p], 0); java.util.Arrays.fill(hi[p], 0); }
                continue;
            }
            float[] u = new float[B];
            for (int i = 0; i < B; i++) u[i] = after < before ? er[B + i] : mic[o + i];
            turnDown(u, yr, B, out, o);
            if (!playing) continue;
            fft(er, ei, false);
            for (int p = 0; p < P; p++) {
                int x = (head + p) % P;
                for (int k = 0; k < N; k++) {
                    float a = xr[x][k], b = xi[x][k], w = STEP / (power[k] + 1e6f);
                    gr[k] = (a * er[k] + b * ei[k]) * w;
                    gi[k] = (a * ei[k] - b * er[k]) * w;
                }
                fft(gr, gi, true);
                for (int i = B; i < N; i++) gr[i] = 0;
                java.util.Arrays.fill(gi, 0);
                fft(gr, gi, false);
                for (int k = 0; k < N; k++) { hr[p][k] += gr[k]; hi[p][k] += gi[k]; }
            }
        }
        return out;
    }

    private static final float[] COS = new float[N / 2], SIN = new float[N / 2];
    static { for (int i = 0; i < N / 2; i++) { COS[i] = (float) Math.cos(2 * Math.PI * i / N); SIN[i] = (float) Math.sin(2 * Math.PI * i / N); } }

    private static void fft(float[] r, float[] m, boolean inverse) {
        for (int i = 1, j = 0; i < N; i++) {
            int bit = N >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { float t = r[i]; r[i] = r[j]; r[j] = t; t = m[i]; m[i] = m[j]; m[j] = t; }
        }
        for (int len = 2; len <= N; len <<= 1) {
            int half = len / 2, step = N / len;
            for (int i = 0; i < N; i += len) for (int k = 0; k < half; k++) {
                float c = COS[k * step], s = inverse ? SIN[k * step] : -SIN[k * step];
                int a = i + k, b = a + half;
                float x = r[b] * c - m[b] * s, y = r[b] * s + m[b] * c;
                r[b] = r[a] - x; m[b] = m[a] - y;
                r[a] += x; m[a] += y;
            }
        }
        if (inverse) for (int i = 0; i < N; i++) { r[i] /= N; m[i] /= N; }
    }
}
