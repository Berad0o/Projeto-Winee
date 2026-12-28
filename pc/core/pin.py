"""
core/pin.py - the spoken PIN that confirms what core/confirm.py holds.

    It is judged here, on the user's transcript, never by the model: the model has
    no tool that takes a PIN. Only a salted hash is kept, in config/api_keys.json
    (`pin`). Without one, the on-screen button is the only way, as before.

    Set or change it:  python core/pin.py
"""
from __future__ import annotations

import hashlib
import hmac
import re
import secrets
import sys
import unicodedata
from pathlib import Path

if __package__ in (None, ""):                       # run as a script
    sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

_ROUNDS = 100_000
_VALUES = {w: i for i, w in enumerate(
    "zero um dois tres quatro cinco seis sete oito nove dez onze doze treze quatorze quinze "
    "dezesseis dezessete dezoito dezenove".split())}
_VALUES |= {"uma": 1, "duas": 2, "meia": 6, "catorze": 14}
_VALUES |= {w: 10 * i for i, w in enumerate(
    "vinte trinta quarenta cinquenta sessenta setenta oitenta noventa".split(), 2)}
_VALUES |= {w: 100 * i for i, w in enumerate(
    "cento duzentos trezentos quatrocentos quinhentos seiscentos setecentos oitocentos novecentos".split(), 1)}
_VALUES["cem"] = 100


def _words(text: str) -> list[str]:
    text = unicodedata.normalize("NFD", (text or "").lower())
    text = "".join(c for c in text if unicodedata.category(c) != "Mn")
    text = re.sub(r"(?<=\d)[\s.,\-]+(?=\d)", "", text)          # 1.234, "1 2 3 4"
    return re.findall(r"\d+|[a-z]+", text)


def digits(text: str) -> str:
    """The number in a sentence, digit by digit: 'mil duzentos e trinta e quatro', 'um dois três quatro', '1234'."""
    out, total, room, joined = "", None, 0, False
    words = _words(text)

    def flush():
        nonlocal out, total
        if total is not None:
            out, total = out + str(total), None

    for i, w in enumerate(words):
        if w == "e":
            joined = True
            continue
        if w == "mil":
            total, room = (total or 1) * 1000, 1000
        elif w in _VALUES or w.isdigit():
            v = _VALUES.get(w, None)
            literal = v is None
            v = int(w) if literal else v
            follows = i + 1 < len(words) and words[i + 1] == "mil"
            if total is not None and 0 < v < room and (joined or room == 1000):
                total += v
            else:
                flush()
                if literal and not follows:
                    out += w                                  # keeps its leading zeros
                    joined, room = False, 0
                    continue
                total = v
            room = 100 if v >= 100 else 10 if v >= 20 else 0
        else:
            flush()
        joined = False
    flush()
    return out


def _hash(pin: str, salt: str) -> str:
    return hashlib.pbkdf2_hmac("sha256", pin.encode(), bytes.fromhex(salt), _ROUNDS).hex()


def _kept() -> dict:
    from memory.config_manager import load_api_keys
    kept = load_api_keys().get("pin")
    return kept if isinstance(kept, dict) and kept.get("hash") else {}


def configured() -> bool:
    return bool(_kept())


def matches(text: str) -> bool:
    said, kept = digits(text), _kept()
    return bool(kept and len(said) == kept.get("size")
                and hmac.compare_digest(_hash(said, kept["salt"]), kept["hash"]))


def mask(text: str) -> str:
    """For logs and summaries: a sentence that carries the PIN is not written down."""
    return "••••" if text and matches(text) else text


def set_pin(pin: str) -> None:
    if not re.fullmatch(r"\d{4,8}", pin or ""):
        raise ValueError("o PIN tem de 4 a 8 números")
    from memory.config_manager import update_config
    salt = secrets.token_hex(16)
    update_config(pin={"salt": salt, "hash": _hash(pin, salt), "size": len(pin)})


if __name__ == "__main__":
    from getpass import getpass
    try:
        set_pin(getpass("Novo PIN (4 a 8 números, não aparece na tela): ").strip())
        print("PIN trocado.")
    except ValueError as e:
        print(f"Não troquei: {e}.")
