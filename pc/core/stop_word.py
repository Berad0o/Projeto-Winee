"""
core/stop_word.py - "para" / "parar" said while she is speaking, recognised here.

The microphone hears her too, and "para" is one of the commonest words she says.
So two recognisers run side by side: one on the microphone, one on the sound
being played. A stop word counts only when she was not saying one herself.
Nothing leaves the computer, and it runs only while she speaks.
"""
from __future__ import annotations

import json
import queue
import sys
import threading
import time
from pathlib import Path
from typing import Callable

_ROOT = Path(__file__).resolve().parent.parent / "voz_local"
_MODEL = _ROOT / "modelo" / "vosk-model-small-pt-0.3"
_WORDS = ("para", "parar")
_GRAMMAR = json.dumps([*_WORDS, "[unk]"])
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

    def feed_mic(self, block) -> None:
        """16 kHz int16, from the audio callback: only queued."""
        self._put("mic", block[:, 0].copy() if block.ndim > 1 else block.copy())

    def feed_out(self, pcm: bytes) -> None:
        """24 kHz int16, as it is handed to the speakers."""
        self._put("out", pcm)

    def reset(self) -> None:
        """She finished."""
        self._put("end", None)

    def _loop(self) -> None:
        mic = out = None
        hers = 0.0
        while True:
            kind, at, sound = self._queue.get()
            try:
                if kind == "end":
                    mic = out = None
                    continue
                if mic is None:
                    mic, out, hers = _Ear(self._vosk, self._model), _Ear(self._vosk, self._model), 0.0
                if kind == "out":
                    if out.hear(_to_16k(sound)):
                        hers = at
                elif mic.hear(sound.astype("int16").tobytes()) and not -_BEFORE <= at - hers <= _AFTER:
                    mic = out = None
                    self._on_stop()
            except Exception as e:
                self._logger(f"error: {e}")
                mic = out = None


def _to_16k(pcm: bytes) -> bytes:
    import numpy as np
    x = np.frombuffer(pcm[:len(pcm) // 2 * 2], dtype=np.int16)
    n = len(x) * 2 // 3
    return np.interp(np.arange(n) * 1.5, np.arange(len(x)), x).astype(np.int16).tobytes()
