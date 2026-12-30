"""
actions/cerebro.py - what only the phone that is the brain does: the spoken
lists, the calendar, the summary of the day, night mode and fury mode, and what
she knows of herself. This side passes the request on over core/a32_link and keeps nothing.
"""
from __future__ import annotations

from core import outcome

_NAME = "cerebro"
_ASKS = ("lista", "agenda", "resumo_do_dia", "modo", "sobre_voce", "quem_fala")
_FIELDS = ("action", "lista", "itens", "dia", "dias", "qual", "estado", "inicio", "fim")


def cerebro(parameters: dict, player=None, **_ctx) -> str:
    params = parameters or {}
    ask = str(params.get("pedido") or "").lower().strip()
    if ask not in _ASKS:
        return outcome.failed(_NAME, "pedido is one of: " + ", ".join(_ASKS))
    try:
        from core import a32_link
        link = a32_link.current
        away = link is None or not link.connected
        if ask == "sobre_voce":
            from core import about
            return about.status() + "\n" + ("CÉREBRO: o celular está desconectado agora" if away else link.ask(ask, {}, timeout=30))
        if away:
            return outcome.failed(_NAME, "the phone (Cérebro) is not connected, and this is done there")
        if ask == "quem_fala":
            sound = link.last_sentence()
            if not sound:
                return outcome.failed(_NAME, "no sentence was heard by this computer's microphone just now")
            import base64
            return link.ask(ask, {"som": base64.b64encode(sound).decode()}, timeout=20)
        return link.ask(ask, {k: str(params[k]) for k in _FIELDS if params.get(k) not in (None, "")}, timeout=30)
    except Exception as e:
        return outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160])


TOOL = {
    "name": _NAME,
    "description": (
        "Things kept on the phone (Cérebro). pedido=lista: shopping and other lists and spoken notes ('anota leite na "
        "lista de compras', 'o que tem na lista?'). pedido=agenda: the user's calendar, read only ('o que tenho "
        "amanhã?'). pedido=resumo_do_dia: weather, calendar, reminders and computer, when the user says 'bom dia' or "
        "asks for a summary. pedido=modo: turns 'modo noturno' or 'modo fúria' on or off, on both devices, or sets the "
        "hours at which night mode comes and goes by itself every day ('modo noturno automático da meia-noite às 8'). "
        "pedido=sobre_voce: how you yourself are now: versions, modes, microphones, today's usage in %, what is connected "
        "and working. Always call it when asked about yourself, your version, your limit or whether something of yours works. "
        "pedido=quem_fala: recognises by the voice who said the last sentence ('quem sou eu?', 'quem está falando?'), or when "
        "the answer depends on the person; never guess it. A voice is taught on the phone: 'aprende a minha voz', said there."
    ),
    "parameters": {
        "type": "OBJECT",
        "properties": {
            "pedido": {"type": "STRING", "description": " | ".join(_ASKS)},
            "action": {"type": "STRING", "description": "lista: adicionar | ver | remover | limpar (only if asked to empty it)"},
            "lista": {"type": "STRING", "description": "lista: its name, e.g. Compras; Notas for loose notes; empty with ver tells which exist"},
            "itens": {"type": "STRING", "description": "lista: the items, separated by ;"},
            "dia": {"type": "STRING", "description": "agenda: first day, YYYY-MM-DD; empty for today"},
            "dias": {"type": "STRING", "description": "agenda: how many days, 1 to 60"},
            "qual": {"type": "STRING", "description": "modo: noturno | furia"},
            "estado": {"type": "STRING", "description": "modo: ligar | desligar | automatico (sets the hours of noturno) | sem_automatico (clears them); empty only tells"},
            "inicio": {"type": "STRING", "description": "modo, automatico: when it turns on, HH:MM; ask if not said"},
            "fim": {"type": "STRING", "description": "modo, automatico: when it turns off, HH:MM; ask if not said"},
        },
        "required": ["pedido"],
    },
    "handler": cerebro,
}
