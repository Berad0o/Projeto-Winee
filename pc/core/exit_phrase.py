"""
core/exit_phrase.py - "Winee Encerrar", the only thing said that closes the app.

The program decides, from the transcript of what the user said, never the model:
there is no tool that closes the assistant. The phrase must be the whole
utterance, the question "É isso que deseja?" follows, and only a plain "sim" in
the next utterance closes it. Anything else puts things back as they were.
"""
from __future__ import annotations

import re
import time
import unicodedata
from difflib import SequenceMatcher

QUESTION = "É isso que deseja?"
WINDOW = 25.0            # seconds the question waits for its answer

_NAMES = ("winee", "winnie", "uini", "vini", "wini", "uine")
_ENDINGS = ("encerrar", "encerar", "enserrar", "incerrar")
_YES = {"sim", "sin", "cim"}


def _words(text: str) -> list[str]:
    text = unicodedata.normalize("NFD", text or "")
    text = "".join(c for c in text if unicodedata.category(c) != "Mn").casefold()
    return re.findall(r"[a-z0-9]+", text)


def _ending(text: str) -> str | None:
    """What was said before "encerrar", joined, when the utterance ends in it.
    Joined because the transcript arrives in pieces that can split a word."""
    said = "".join(_words(text))
    for ending in _ENDINGS:
        if said.endswith(ending):
            return said[:-len(ending)]
    return None


def is_phrase(text: str) -> bool:
    name = _ending(text)
    return bool(name) and 3 <= len(name) <= 8 and any(
        SequenceMatcher(None, name, known).ratio() >= 0.66 for known in _NAMES)


def is_yes(text: str) -> bool:
    words = _words(text)
    if not words or len(words) > 5 or "nao" in words:
        return False
    return words[0] in _YES or "".join(words) in _YES


class ExitPhrase:
    def __init__(self):
        self._until = 0.0

    @property
    def waiting(self) -> bool:
        return time.monotonic() < self._until

    def cancel(self) -> None:
        self._until = 0.0

    def heard(self, text: str) -> str:
        """One whole utterance: 'ask', 'close', 'cancel' or '' (not about this)."""
        if not _words(text):
            return ""
        if is_phrase(text):
            self._until = time.monotonic() + WINDOW
            return "ask"
        if not self.waiting:
            return ""
        if "deseja" in "".join(_words(text)):     # the question itself, from the speakers
            return ""
        self.cancel()
        return "close" if is_yes(text) else "cancel"
