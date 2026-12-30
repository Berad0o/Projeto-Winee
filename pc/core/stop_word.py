"""
core/stop_word.py - "para" / "parar" said while she is speaking, recognised here.

The microphone hears her too, and "para" is one of the commonest words she says.
So her voice is taken out of the microphone (core/echo_cancel) and the sound being
played is recognised beside it: a stop word counts only when she was not saying one
herself and more is heard than what is usually left of her, or when it is far more. The microphone as it came is
listened to as well, but believed only with someone talking over her.
Nothing leaves the computer, and it runs only while she speaks. It does not depend
on the microphone being on: like "Winee On", it is always heard.

When she cannot be heard by this microphone (headphones), or speaks through another
device, there is no echo of ours to weigh the word against: heard is enough. Whoever is
speaking knows if the word was her own.
"""
from __future__ import annotations

import json
import queue
import sys
import threading
import time
from collections import deque
from pathlib import Path
from typing import Callable

_ROOT = Path(__file__).resolve().parent.parent / "voz_local"
_MODEL = _ROOT / "modelo" / "vosk-model-small-pt-0.3"
_WORDS = ("para", "parar")
# "Winee, para", as this model hears it.
_GRAMMAR = json.dumps([*_WORDS, "oi ni para", "vinho para", "vim para", "rainha para", "[unk]"])
# Her own word reaches the microphone this many seconds after it was handed to
# the speakers. A little before, too: each side is judged in steps.
_BEFORE, _AFTER = 0.3, 1.2


def is_ready() -> bool:
    return (_ROOT / "lib" / "vosk" / "__init__.py").is_file() and (_MODEL / "final.mdl").is_file()


class _Ear:
    """One recogniser over a stream; tells when a new stop word shows up."""

    def __init__(self, vosk, model):
        self._rec = vosk.KaldiRecognizer(model, 16000, _GRAMMAR)
        self._seen = 0

    def hear(self, pcm: bytes) -> bool:
        done = self._rec.AcceptWaveform(pcm)
        text = json.loads(self._rec.Result())["text"] if done else json.loads(self._rec.PartialResult())["partial"]
        n = sum(w in _WORDS for w in text.split())
        new, self._seen = n > self._seen, 0 if done else n
        return new


class StopWord:
    def __init__(self, on_stop: Callable[[], None], logger: Callable[[str], None] = print):
        self._on_stop, self._logger = on_stop, logger
        self._queue: queue.Queue = queue.Queue(maxsize=400)
        self.ready = False
        self._hers_at = -99.0

    def hers(self) -> bool:
        """She said one just now: another device that heard "para" heard her."""
        return time.monotonic() - self._hers_at < 3.0

    def start(self) -> bool:
        """Load the model (about a second). Never raises."""
        if self.ready:
            return True
        try:
            if not is_ready():
                raise FileNotFoundError("voz_local não tem o modelo em português")
            lib = str(_ROOT / "lib")
            if lib not in sys.path:
                sys.path.append(lib)
            import vosk
            vosk.SetLogLevel(-1)
            self._vosk, self._model = vosk, vosk.Model(str(_MODEL))
        except Exception as e:
            self._logger(f"could not start: {e}")
            return False
        self.ready = True
        threading.Thread(target=self._loop, daemon=True, name="StopWord").start()
        return True

    def _put(self, kind: str, sound) -> None:
        if self.ready:
            try:
                self._queue.put_nowait((kind, time.monotonic(), sound))
            except queue.Full:
                pass

    def feed_mic(self, block, alone: bool = False) -> None:
        """16 kHz int16, from the audio callback: only queued. alone: what plays here is not in it."""
        self._put("alone" if alone else "mic", block[:, 0].copy() if block.ndim > 1 else block.copy())

    def feed_out(self, pcm: bytes) -> None:
        """24 kHz int16, as it is handed to the speakers."""
        self._put("out", pcm)

    def reset(self) -> None:
        """She finished."""
        self._put("end", None)

    def _loop(self) -> None:
        import numpy as np
        from core.echo_cancel import Align, B, Echo
        echo, align = Echo(16), Align()           # what they learned of the room stays from one answer to the next
        usual, lately = deque(maxlen=60), deque(maxlen=12)
        playing = deque(maxlen=6)                 # the room goes on sounding a little after she pauses
        mic = raw = out = None
        learned = 0
        left = ref_left = np.zeros(0)
        while True:
            kind, at, sound = self._queue.get()
            try:
                if kind == "end":
                    mic = raw = out = None
                    continue
                if mic is None:
                    mic, raw, out = (_Ear(self._vosk, self._model) for _ in range(3))
                    lately.clear()
                    age = 0
                if kind == "out":
                    sound = _to_16k(sound)
                    align.played(at, sound.astype(float))
                    if out.hear(sound.tobytes()):
                        self._hers_at = at
                    continue
                if kind == "alone":
                    if raw.hear(sound.astype(np.int16).tobytes()):
                        mic = raw = out = None
                        self._on_stop()
                    continue
                age += 1
                learned += 1
                m = np.concatenate([left, sound])
                r = np.concatenate([ref_left, align.reference(at, sound.astype(float))])
                whole = len(m) // B * B
                left, ref_left, played = m[whole:], r[whole:], r[:whole]
                clean = echo.clean(m[:whole], played)
                level = float(np.sqrt(np.mean(clean ** 2)))
                playing.append(float(np.sqrt(np.mean(played ** 2))))
                share = level / (max(playing) + 200)
                usual.append(share)
                middle = sorted(usual)[len(usual) // 2]
                # Only once the filter knows what is playing: before that everything is "above the usual".
                more = share / (middle + 1e-6) if level > 60 and len(usual) >= 15 and played.any() else 0
                lately.append((more, more if level > 250 else 0))
                someone, loud = (max(v) for v in zip(*lately))
                loose = raw.hear(sound.astype(np.int16).tobytes()) and loud >= 4
                said = mic.hear(np.clip(clean, -32000, 32000).astype(np.int16).tobytes()) or loose
                over = loud >= 5 and age > 60 and learned > 160      # the filter has settled, and this is far more than her
                hers = -_BEFORE <= at - self._hers_at <= _AFTER
                if said and (over or not hers and (someone >= 1.5 or len(usual) < 15)):
                    mic = raw = out = None
                    self._on_stop()
            except Exception as e:
                self._logger(f"error: {e}")
                mic = raw = out = None


def _to_16k(pcm: bytes) -> np.ndarray:
    import numpy as np
    x = np.frombuffer(pcm[:len(pcm) // 2 * 2], dtype=np.int16)
    n = len(x) * 2 // 3
    return np.interp(np.arange(n) * 1.5, np.arange(len(x)), x).astype(np.int16)
