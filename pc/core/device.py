"""
core/device.py - which of the user's computers this is. The program is the same on
all of them; `device` in the settings tells them apart, and without it this is the PC.
"""
from __future__ import annotations


def _read() -> dict:
    try:
        from memory.config_manager import load_api_keys
        d = load_api_keys().get("device")
        return d if isinstance(d, dict) else {}
    except Exception:
        return {}


_D = _read()
ID = str(_D.get("id") or "pc")                          # as the phone knows it
KIND = {"pc": "PC", "notebook": "Notebook"}.get(ID, ID.capitalize())
NAME = str(_D.get("name") or f"{KIND} Berad0o")
SPOKEN = NAME.replace("0o", "o")                       # said out loud, the zero would be read as a number
WHERE = {"pc": "PC", "notebook": "Notebook", "cerebro": "Cérebro", "todos": "todos os aparelhos"}
