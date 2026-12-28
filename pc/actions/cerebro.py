"""
actions/cerebro.py - what only the phone that is the brain does: the spoken
lists, the calendar, the summary of the day, night mode and fury mode. This
side passes the request on over core/a32_link and keeps nothing.
"""
from __future__ import annotations

from core import outcome

_NAME = "cerebro"
_ASKS = ("lista", "agenda", "resumo_do_dia", "modo")
_FIELDS = ("action", "lista", "itens", "dia", "dias", "qual", "estado")


def cerebro(parameters: dict, player=None, **_ctx) -> str:
    params = parameters or {}
    ask = str(params.get("pedido") or "").lower().strip()
    if ask not in _ASKS:
        return outcome.failed(_NAME, "pedido is one of: " + ", ".join(_ASKS))
    try:
        from core import a32_link
        link = a32_link.current
        if link is None or not link.connected:
            return outcome.failed(_NAME, "the phone (Cérebro) is not connected, and this is done there")
        return link.ask(ask, {k: str(params[k]) for k in _FIELDS if params.get(k) not in (None, "")}, timeout=30)
    except Exception as e:
        return outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160])


TOOL = {
    "name": _NAME,
    "description": (
        "Things kept on the phone (Cérebro). pedido=lista: shopping and other lists and spoken notes ('anota leite na "
        "lista de compras', 'o que tem na lista?'). pedido=agenda: the user's calendar, read only ('o que tenho "
        "amanhã?'). pedido=resumo_do_dia: weather, calendar, reminders and computer, when the user says 'bom dia' or "
        "asks for a summary. pedido=modo: turns 'modo noturno' or 'modo fúria' on or off, on both devices."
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
            "estado": {"type": "STRING", "description": "modo: ligar | desligar; empty only tells"},
        },
        "required": ["pedido"],
    },
    "handler": cerebro,
}
