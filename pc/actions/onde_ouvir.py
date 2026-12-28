"""
actions/onde_ouvir.py - which microphone listens and which speaker answers: this
computer, another one, the phone that is the brain, or all. The choice lives on the phone
(core/a32_link), so it is the same whoever is asked.
"""
from __future__ import annotations

from core import device, outcome

_NAME = "onde_ouvir"
_MIC = ("pc", "notebook", "cerebro", "todos")
_VOICE = (*_MIC, "auto")


def onde_ouvir(parameters: dict, player=None, **_ctx) -> str:
    params = parameters or {}
    mic = str(params.get("mic") or "").lower().strip()
    voice = str(params.get("voice") or "").lower().strip()
    if not mic and not voice:
        try:
            from core import a32_link
            link = a32_link.current
            if link is None:
                return outcome.failed(_NAME, "the link is not running yet")
            return outcome.done(_NAME, **link.where())
        except Exception as e:
            return outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160])
    if mic not in ("", *_MIC) or voice not in ("", *_VOICE):
        return outcome.failed(_NAME, "mic is pc, notebook, cerebro or todos; voice is one of those or auto")
    try:
        from core import a32_link
        link = a32_link.current
        if link is None or not link.connected:
            return outcome.failed(_NAME, "the phone (Cérebro) is not connected, so this computer listens and answers")
        if link.set_route(mic, voice):
            return outcome.done(_NAME, mic=link.mic, voice=link.voice)
        return outcome.unverified(_NAME, "the phone did not confirm")
    except Exception as e:
        return outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160])


TOOL = {
    "name": _NAME,
    "description": (
        f"Chooses which microphone listens and where the answers are heard: the PC, the notebook (this computer is "
        f"'{device.ID}'), the phone ('Cérebro', the brain, the Galaxy A32) or all of them. For requests such as 'mude o microfone "
        "para o PC', 'mude o microfone para o Cérebro', 'ligue todos os microfones', 'ligue o microfone "
        "do Cérebro e do PC', 'responda pelo PC', 'responda pelo Cérebro', 'responda onde eu falar'. "
        "Not for turning the microphone off, and not for picking an audio device of this computer. "
        "Set only what was asked. With NOTHING set it changes nothing and tells which microphones are on "
        "right now and where the answers are heard: call it that way whenever the user asks, never answer "
        "that from memory."
    ),
    "parameters": {
        "type": "OBJECT",
        "properties": {
            "mic": {"type": "STRING", "description": "who listens: pc | notebook | cerebro | todos"},
            "voice": {"type": "STRING",
                      "description": "who speaks: pc | notebook | cerebro | todos | auto (wherever it was heard)"},
        },
    },
    "handler": onde_ouvir,
}
