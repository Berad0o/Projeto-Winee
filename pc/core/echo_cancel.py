"""
core/echo_cancel.py - takes her own voice out of the microphone while she speaks,
so a word said over her can be recognised (core/stop_word).

The same filter the phone uses (Winee Android, Echo.java): adaptive, partitioned,
in the frequency domain, then each frequency is turned down by how much of the
predicted echo usually stays in it. On a phone the audio clocks say what was
playing when a sound was captured; here Align finds that delay by comparing the two.
"""
from __future__ import annotations

import numpy as np

B, N = 256, 512                 # 16 ms steps at 16 kHz
_STEP = 0.35


class Echo:
    def __init__(self, parts: int = 8):
        k = N // 2 + 1
        self._x = np.zeros((parts, k), complex)
        self._h = np.zeros((parts, k), complex)
        self._power = np.zeros(k)
        self._old = np.zeros(B)
        self._win = np.sin(np.pi * np.arange(N) / N)
        self._last_e, self._last_y, self._tail = np.zeros(B), np.zeros(B), np.zeros(B)
        self._se, self._sy, self._stays = np.zeros(k), np.zeros(k), np.zeros(k)

    def clean(self, mic: np.ndarray, ref: np.ndarray) -> np.ndarray:
        """The microphone without her. Lengths are the same multiple of B."""
        mic, ref = mic.astype(float), ref.astype(float)
        return np.concatenate([self._one(mic[o:o + B], ref[o:o + B]) for o in range(0, len(mic), B)])

    def _one(self, mic, ref):
        self._x = np.roll(self._x, 1, axis=0)
        self._x[0] = np.fft.rfft(np.concatenate([self._old, ref]))
        self._old = ref
        now = (np.abs(self._x) ** 2).sum(axis=0)
        self._power = np.maximum(now, 0.9 * self._power)
        playing = now.sum() >= 5e5
        y = np.fft.irfft((self._x * self._h).sum(axis=0), N)[B:] if playing else np.zeros(B)
        e = mic - y
        if not np.sum(e * e) < 1e14:                    # it ran away: learn again
            self._h[:] = 0
            return mic
        out = self._turn_down(e if np.sum(e * e) < np.sum(mic * mic) else mic, y)
        if playing:
            g = np.fft.irfft(np.conj(self._x) * np.fft.rfft(np.concatenate([np.zeros(B), e]))
                             * (_STEP / (self._power + 1e6)), N, axis=1)
            g[:, B:] = 0
            self._h += np.fft.rfft(g, axis=1)
        return out

    def _turn_down(self, e, y):
        er = np.fft.rfft(np.concatenate([self._last_e, e]) * self._win)
        yr = np.fft.rfft(np.concatenate([self._last_y, y]) * self._win)
        self._last_e, self._last_y = e, y
        self._se = 0.5 * (self._se + np.abs(er) ** 2)
        self._sy = 0.5 * (self._sy + np.abs(yr) ** 2)
        now = self._se / (self._sy + 1e3)
        self._stays = np.where(now < self._stays, 0.95 * self._stays + 0.05 * now,
                               np.minimum(1, self._stays * 1.01 + 1e-6))
        er *= np.sqrt(np.maximum(0.01, 1 - 2 * self._stays * self._sy / (self._se + 1)))
        v = np.fft.irfft(er, N) * self._win
        out, self._tail = v[:B] + self._tail, v[B:]
        return out


class Align:
    """What was playing when a block was captured. Both streams are placed by the
    time they were handed over; the constant rest is found by comparing them."""

    RATE, KEPT, MOST = 16000, 16000 * 4, 16000 * 9 // 10

    def __init__(self):
        self._out = np.zeros(self.KEPT)
        self._mic = np.zeros(self.KEPT)
        self._end = None            # sample number, on one clock, just after the last one kept
        self._mic_end = None
        self._delay = None          # samples from handing over to hearing it
        self._other = 0             # times in a row it seemed to be another
        self._since = 0

    def played(self, at: float, pcm: np.ndarray) -> None:
        n, start = len(pcm), int(at * self.RATE)
        if self._end is None or start > self._end + self.RATE // 5:
            self._shift_out(start - self._end if self._end is not None else 0)     # a silence between two answers
            self._end = start
        self._shift_out(n)
        self._out[-n:] = pcm
        self._end += n

    def _shift_out(self, n: int) -> None:
        n = min(max(0, n), self.KEPT)
        if n:
            self._out = np.concatenate([self._out[n:], np.zeros(n)])

    def reference(self, at: float, mic: np.ndarray) -> np.ndarray:
        """For a block whose last sample was captured at `at`."""
        n, end = len(mic), int(at * self.RATE)
        if self._mic_end is not None and abs(end - self._mic_end - n) < self.RATE // 10:
            end = self._mic_end + n                    # callbacks jitter, the sound does not
        self._mic_end = end
        self._mic = np.concatenate([self._mic[n:], mic])
        self._since += n
        if self._since >= self.RATE and self._end is not None:
            self._since = 0
            self._find()
        if self._delay is None or self._end is None:
            return np.zeros(n)
        return self._slice(end - self._delay + 640, n)   # 40 ms early: the filter finds the rest

    def _slice(self, end: int, n: int) -> np.ndarray:
        hi = self.KEPT - (self._end - end)
        out = np.zeros(n)
        a, b = max(0, hi - n), min(self.KEPT, hi)
        if b > a:
            out[a - (hi - n):b - (hi - n)] = self._out[a:b]
        return out

    def _find(self) -> None:
        n = self.RATE * 2
        mic, ref = self._mic[-n:], self._slice(self._mic_end, n + self.MOST)
        if np.sqrt(np.mean(ref ** 2)) < 100:
            return
        size = 1 << 16
        cross = np.fft.rfft(mic, size) * np.conj(np.fft.rfft(ref, size))
        c = np.abs(np.fft.irfft(cross / (np.abs(cross) + 1e-3 * np.abs(cross).max() + 1), size))
        # ref begins MOST samples before mic does: a lag of k means a delay of MOST + k.
        lags = np.concatenate([c[-self.MOST:], c[:1]])
        best = int(np.argmax(lags))
        if lags[best] <= 8 * np.median(lags):
            return
        # The room's reflections move the peak a little, and the filter would learn anew each time.
        self._other = self._other + 1 if self._delay is not None and abs(best - self._delay) > self.RATE // 25 else 0
        if self._delay is None or self._other >= 2:
            self._delay, self._other = best, 0
