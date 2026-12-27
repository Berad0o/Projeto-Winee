"""
actions/celular.py - commands for the phone that is the brain (core/a32_link):
its volume, its microphone, and something said through its speaker. They travel
over the link, so they work with the microphone of either side turned off.
"""
from __future__ import annotations

from core import outcome

_NAME = "celular"
_ACTIONS = ("volume", "microfone_ligar", "microfone_desligar", "falar")


def celular(parameters: dict, player=None, **_ctx) -> str:
    params = parameters or {}
    action = str(params.get("action") or "").lower().strip()
    value = str(params.get("value") or "").strip()
    if action not in _ACTIONS:
        return outcome.failed(_NAME, "action is one of: " + ", ".join(_ACTIONS))
    if action in ("volume", "falar") and not value:
        return outcome.failed(_NAME, "value is missing: the percentage, or the words to say")
    try:
        from core import a32_link
        link = a32_link.current
        if link is None or not link.connected:
            return outcome.failed(_NAME, "the phone (Cérebro) is not connected")
        return link.ask(action, {"value": value})
    except Exception as e:
        return outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160])


TOOL = {
    "name": _NAME,
    "description": (
        "Commands the phone that is the brain ('Cérebro', 'o celular', the Galaxy A32), even while its "
        "microphone or this one is off: its volume, turning its microphone on or off, or saying something "
        "out loud there ('avise no celular que...'). To choose which device listens or answers, use onde_ouvir."
    ),
    "parameters": {
        "type": "OBJECT",
        "properties": {
            "action": {"type": "STRING", "description": " | ".join(_ACTIONS)},
            "value": {"type": "STRING", "description": "volume: 0 to 100; falar: the words, in Portuguese"},
        },
        "required": ["action"],
    },
    "handler": celular,
}
