"""
core/mic_voice.py - "Winee On" / "Winee Off": opening and closing the microphone
by voice, recognised on this computer.

WHY IT IS LOCAL
    With the microphone muted nothing is sent to the assistant's model, so the
    model cannot hear "Winee On". The phrase is recognised here, by Vosk (a small
    offline recogniser kept in voz_local/), and the sound never leaves the machine.

HOW
    feed() is called from the audio callback and only queues the block. This
    module's thread cuts the sound into utterances by loudness against the room's
    own level, and only a SHORT utterance is recognised at all. It must be the
    phrase and nothing else: "Winee ontem..." or a sentence that contains the name
    is not a command.

TWICE
    That recogniser knows only the phrase, so whatever is alike becomes it. What it
    takes for a command is heard again with the whole language to choose from
    (sounds_like), as smart speakers do. Same rule as the phone's Wake.java.
"""
from __future__ import annotations

import json
import queue
import re
import sys
import threading
from collections import deque
from pathlib import Path
from typing import Callable

_ROOT = Path(__file__).resolve().parent.parent / "voz_local"
_LIB = _ROOT / "lib"
_MODEL = _ROOT / "modelo" / "vosk-model-small-en-us-0.15"

SAMPLE_RATE = 16000
# How the English model spells what a Brazilian says for "Winee".
_NAMES = ("winnie", "weenie")
_GRAMMAR = json.dumps([f"{n} {w}" for n in _NAMES for w in ("on", "off")]
                      + list(_NAMES) + ["[unk]"])

_PAD = 0.35          # seconds kept from before the voice rises
_HANG = 0.6          # seconds of quiet that end an utterance
_MIN, _MAX = 0.35, 2.6     # voiced length of something that can be the phrase
_MIN_LEVEL = 90.0    # int16 RMS below this is never a voice
_RATIO = 1.8         # how far above the room a voice has to be
_CONF = 0.6
_MAX_UNK = 0.3       # a breath or a click beside the phrase, not another word


# "Winee" comes out as we knew, when you, why me...
_SOUNDS = {
    "on": re.compile(r"(why|whiny|while|windy|y|we|when)( \S+){0,2} (on|own|one|home|neon|leone?)|(we|when|for) (you|knew|know)"),
    "off": re.compile(r"(why|whiny|while|windy|y|we|we've|when)( \S+){0,2} (off|of)"),
}


def sounds_like(text: str, word: str) -> bool:
    return bool(_SOUNDS[word].fullmatch(text.strip()))


def is_ready() -> bool:
    return (_LIB / "vosk" / "__init__.py").is_file() and (_MODEL / "am" / "final.mdl").is_file()


def command_in(words: list[dict]) -> str:
    """'on', 'off' or '' for a recogniser's word list."""
    core = []
    for w in words:
        if w.get("word") == "[unk]":
            if float(w.get("end", 0)) - float(w.get("start", 0)) > _MAX_UNK:
                return ""
            continue
        core.append(w)
    if len(core) != 2 or core[0].get("word") not in _NAMES or core[1].get("word") not in ("on", "off"):
        return ""
    if float(core[0].get("conf", 0)) < 0.45 or float(core[1].get("conf", 0)) < _CONF:
        return ""
    return core[1]["word"]


class MicVoiceDetector:
    def __init__(self, on_command: Callable[[str], None],
                 logger: Callable[[str], None] = print):
        self._on_command = on_command
        self._logger = logger
        self._queue: queue.Queue = queue.Queue(maxsize=100)
        self._running = False
        self._model = None
        self._vosk = None
        self._free = None
        self._clear()

    @property
    def ready(self) -> bool:
        return self._running

    def start(self) -> bool:
        """Load the model (about a second) and start listening. Never raises."""
        if self._running:
            return True
        try:
            if not is_ready():
                raise FileNotFoundError("voz_local não está completa")
            if str(_LIB) not in sys.path:
                sys.path.append(str(_LIB))      # last: never shadows the app's packages
            import vosk
            vosk.SetLogLevel(-1)
            self._vosk = vosk
            self._model = vosk.Model(str(_MODEL))
        except Exception as e:
            self._logger(f"could not start: {e}")
            return False
        self._running = True
        threading.Thread(target=self._loop, daemon=True, name="MicVoiceThread").start()
        return True

    def stop(self) -> None:
        self._running = False
        try:
            self._queue.put_nowait(None)
        except queue.Full:
            pass

    def feed(self, block) -> None:
        """From the audio callback: must stay cheap and never block."""
        if not self._running:
            return
        try:
            self._queue.put_nowait(block[:, 0].copy() if block.ndim > 1 else block.copy())
        except Exception:
            pass

    # -- this module's own thread ---------------------------------------------

    def _clear(self) -> None:
        self._levels: deque = deque()     # (seconds, rms) of the last few seconds
        self._level_time = 0.0
        self._pre: deque = deque()
        self._pre_time = 0.0
        self._segment: list | None = None
        self._line = _MIN_LEVEL
        self._voiced = 0.0
        self._quiet = 0.0

    def _loop(self) -> None:
        while self._running:
            block = self._queue.get()
            if block is None:
                break
            try:
                word = self.push(block)
                if word:
                    self._on_command(word)
            except Exception as e:
                self._logger(f"error: {e}")
                self._clear()

    def push(self, block) -> str:
        """One block of 16 kHz int16 sound; the command it completes, or ''."""
        import numpy as np
        secs = len(block) / SAMPLE_RATE
        rms = float(np.sqrt(np.mean(block.astype(np.float32) ** 2))) if len(block) else 0.0

        self._levels.append((secs, rms))
        self._level_time += secs
        while self._level_time > 5.0:
            self._level_time -= self._levels.popleft()[0]
        # The line a voice must cross is held while an utterance is open, or the
        # voice itself would raise it; an utterance that outlasts the phrase is
        # something else (music got louder), so the line follows the room again.
        if self._segment is None or self._voiced > _MAX:
            ranked = sorted(v for _s, v in self._levels)
            low, high = ranked[int(len(ranked) * 0.35)], ranked[int(len(ranked) * 0.85)]
            line = low * _RATIO
            if high < low * 4:          # steady sound such as music: clear its beats too
                line = max(line, high * 1.15)
            self._line = max(_MIN_LEVEL, line)
        loud = rms > self._line

        if self._segment is None:
            self._pre.append((secs, block))
            self._pre_time += secs
            while self._pre_time > _PAD + secs and len(self._pre) > 1:
                self._pre_time -= self._pre.popleft()[0]
            if not loud:
                return ""
            self._segment = [b for _s, b in self._pre]
            self._voiced, self._quiet = secs, 0.0
            self._pre.clear()
            self._pre_time = 0.0
            return ""

        if self._voiced + self._quiet <= _MAX + _HANG:
            self._segment.append(block)
        if loud:
            self._voiced += self._quiet + secs
            self._quiet = 0.0
            return ""
        self._quiet += secs
        if self._quiet < _HANG:
            return ""
        segment, voiced = self._segment, self._voiced
        self._segment = None
        if not _MIN <= voiced <= _MAX:
            return ""
        return self._recognise(np.concatenate(segment))

    def _recognise(self, pcm) -> str:
        rec = self._vosk.KaldiRecognizer(self._model, SAMPLE_RATE, _GRAMMAR)
        rec.SetWords(True)
        words: list[dict] = []
        # A quiet tail makes the recogniser commit to the last word.
        data = pcm.astype("int16").tobytes() + b"\0\0" * (SAMPLE_RATE // 4)
        if rec.AcceptWaveform(data):
            words += json.loads(rec.Result()).get("result", [])
        words += json.loads(rec.FinalResult()).get("result", [])
        self.last_words = words
        word = command_in(words)
        return word if word and self._sure(pcm, word) else ""

    def _sure(self, pcm, word: str) -> bool:
        """The second look, free to hear anything."""
        if self._free is None:
            self._free = self._vosk.KaldiRecognizer(self._model, SAMPLE_RATE)
            self._free.SetMaxAlternatives(3)
        else:
            self._free.Reset()
        found = []
        data = b"\0\0" * (SAMPLE_RATE // 5) + pcm.astype("int16").tobytes() + b"\0\0" * (SAMPLE_RATE // 2)
        if self._free.AcceptWaveform(data):
            found += json.loads(self._free.Result()).get("alternatives", [])
        found += json.loads(self._free.FinalResult()).get("alternatives", [])
        texts = [a.get("text", "") for a in found]
        yes = any(sounds_like(t, word) for t in texts)
        self._logger(f"Winee {word}: {'confirmed' if yes else 'dropped'} {texts}")
        return yes