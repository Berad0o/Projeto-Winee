"""
actions/minhas_memorias.py - the user's Obsidian notes ("Minhas Memórias"): reading all
of them, writing on the page Projeto Winee only.

What the assistant remembers is copied into that page by core/vault.sync, called
when the memory is saved.
"""
from __future__ import annotations

from core import outcome, vault

_NAME = "minhas_memorias"
_MAX = 7000


def minhas_memorias(parameters: dict, player=None, **_ctx) -> str:
    params = parameters or {}
    query = str(params.get("query") or "").strip()
    action = str(params.get("action") or ("search" if query else "index")).lower().strip()
    try:
        if vault.root() is None:
            return outcome.failed(_NAME, "the Minhas Memórias folder was not found beside the app")
        if action == "index":
            return outcome.untrusted("obsidian", vault.index()[:_MAX])
        if action == "read":
            page = vault.read(query)
            if page is None:
                return outcome.failed(_NAME, "no page has that name; use search or index", page=query)
            return outcome.untrusted("obsidian", f"{page[0]}\n{page[1]}"[:_MAX])
        if action == "search":
            hits = vault.search(query)
            if not hits:
                return outcome.failed(_NAME, "nothing in the notes matches; try index", query=query)
            return outcome.untrusted("obsidian", "\n".join(hits)[:_MAX])
        if action in ("add", "replace", "remove"):
            vault.edit_project(action, str(params.get("text") or ""), query)
            return outcome.done(_NAME, change=action, page="Projeto Winee")
        return outcome.failed(_NAME, "action is index, read, search, add, replace or remove")
    except ValueError as e:
        return outcome.failed(_NAME, str(e))
    except Exception as e:
        return outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160])


TOOL = {
    "name": _NAME,
    "description": (
        "The user's own Obsidian notes, 'Minhas Memórias' (once called 'Meu Cérebro'): who they are, college, "
        "projects, plans, hobbies, how they like answers. You already know what [MINHAS MEMÓRIAS] shows; "
        "search or read here, unasked, for what is not there, before saying you do not know something about them or "
        "their projects. You write on one page, Projeto Winee: add a note, or replace or remove a "
        "line, when the user asks for it or states a decision about this project. Remove only on "
        "an explicit request. Facts about the user go in save_memory, which copies itself to "
        "that page: never write them twice. Keys and passwords come back as [oculto]."
    ),
    "parameters": {
        "type": "OBJECT",
        "properties": {
            "action": {"type": "STRING",
                       "description": "index (what pages exist) | search (words in every page) | "
                                      "read (one whole page) | add (a note on Projeto Winee) | "
                                      "replace | remove (one line of Projeto Winee)"},
            "query": {"type": "STRING",
                      "description": "search: words in Portuguese. read: the page's name. "
                                     "replace, remove: words of the line to change"},
            "text": {"type": "STRING", "description": "add, replace: the new line, in Portuguese"},
        },
        "required": ["action"],
    },
    "handler": minhas_memorias,
}
