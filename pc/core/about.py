"""
core/about.py - what she knows of herself on this computer: her version, what each
mode does and what is working right now.
"""
from __future__ import annotations

import re
from pathlib import Path

from core import device

_THEME = Path(__file__).resolve().parent.parent / "gui" / "theme.py"
_version = ""

_WHAT = (
    "Modo noturno: você responde baixo e com poucas palavras, ignora barulho e conversa, não dá avisos que ninguém pediu "
    "e a tela fica preta; lembretes continuam. Liga por voz, pela lua na tela do celular, ou sozinho no horário que o "
    "usuário escolher, por voz ou pelo relógio na tela do celular. Modo fúria: brincadeira em que você fala furiosa e reclamando, mas faz "
    "tudo igual; a tela fica vermelha. Os dois podem ficar ligados juntos, e valem nos computadores e no celular. "
    "“Winee On” e “Winee Off” ligam e desligam o microfone. “Para” ou “parar”, dito enquanto você fala, faz você se calar "
    "na hora e voltar a ouvir, mesmo com o microfone desligado; quem cuida disso é o programa. ")


def version() -> str:
    """PC_VERSION, read as text once: this must not load the interface."""
    global _version
    if not _version:
        try:
            _version = re.search(r'^PC_VERSION\s*=\s*"([^"]+)"', _THEME.read_text(encoding="utf-8"), re.M).group(1)
        except (OSError, AttributeError):
            return "desconhecida"
    return _version


def prompt(night: bool, fury: bool, hours: str) -> str:
    return (f"[SOBRE VOCÊ MESMA]\nVocê é a Winee do {device.KIND} ({device.SPOKEN}), versão {version()}; a do celular (Cérebro) é outra. "
            f"“Este computador” é este {device.KIND}. {_WHAT}"
            f"Agora: modo noturno {'ligado' if night else 'desligado'}; modo noturno automático "
            f"{'programado, ' + hours + ', todos os dias' if hours else 'não programado'}; modo fúria "
            f"{'ligado' if fury else 'desligado'}. Se disserem só “para” ou “parar”, não responda nada. Para o que pode mudar "
            f"(versão no celular, uso de hoje, microfones, conexões, se algo funciona), chame cerebro com pedido=sobre_voce; "
            f"nunca responda isso de memória.\n")


def status() -> str:
    """This side's part, asked at this moment."""
    from core import stop_word
    from core.mic_voice import is_ready
    return (f"{device.NAME} (este computador): versão {version()}; Winee On e Winee Off: {'instalado' if is_ready() else 'faltam arquivos'}; "
            f"comando para: {'instalado' if stop_word.is_ready() else 'faltam arquivos'}.")
