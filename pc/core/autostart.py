"""
core/autostart.py - "Winee" in Windows' own list of startup apps.

    The entry stays in the list, and Windows' switch there (Settings > Apps >
    Startup, or Task Manager) and the button in the app are the same thing: both
    are the StartupApproved value Windows keeps.

    Windows shows the name and icon of the file it starts, and pythonw.exe would
    read "Python". So a tiny Winee.exe, built here from tools/winee_launcher.cs
    with the compiler that comes with Windows, starts main.py.

    By hand:  python core/autostart.py on | off | status
"""
from __future__ import annotations

import os
import struct
import subprocess
import sys
import time
from pathlib import Path

NAME = "Winee"
_OLD = ("JARVIS_AI",)                               # what earlier versions wrote
_APP = Path(__file__).resolve().parent.parent
_EXE = _APP / "Winee.exe"
_SOURCE = _APP / "tools" / "winee_launcher.cs"
_RUN = r"Software\Microsoft\Windows\CurrentVersion\Run"
_APPROVED = r"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run"


def _read(path: str, name: str):
    import winreg
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, path) as key:
            return winreg.QueryValueEx(key, name)[0]
    except OSError:
        return None


def _command() -> str:
    pythonw = Path(sys.executable).with_name("pythonw.exe")
    return f'"{_EXE}" "{pythonw if pythonw.exists() else sys.executable}"'


def build() -> None:
    """Winee.exe, when it is missing or older than its source."""
    if _EXE.is_file() and _EXE.stat().st_mtime >= _SOURCE.stat().st_mtime:
        return
    csc = Path(os.environ["WINDIR"]) / "Microsoft.NET" / "Framework64" / "v4.0.30319" / "csc.exe"
    icon = _APP / "config" / "jarvis.ico"
    done = subprocess.run([str(csc), "/nologo", "/target:winexe", f"/out:{_EXE}",
                           *([f"/win32icon:{icon}"] if icon.is_file() else []), str(_SOURCE)],
                          capture_output=True, creationflags=0x08000000, timeout=60)
    if done.returncode or not _EXE.is_file():
        raise RuntimeError("não consegui criar o Winee.exe: " + done.stdout.decode("mbcs", "replace")[-300:])


def enabled() -> bool:
    """It is in the list and its switch is on."""
    state = _read(_APPROVED, NAME)
    return _read(_RUN, NAME) is not None and not (state and state[0] & 1)


def set_enabled(on: bool) -> None:
    """In the list either way; `on` is the switch."""
    import winreg
    build()
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, _RUN) as key:
        winreg.SetValueEx(key, NAME, 0, winreg.REG_SZ, _command())
    when = 0 if on else int((time.time() + 11644473600) * 10_000_000)
    with winreg.CreateKey(winreg.HKEY_CURRENT_USER, _APPROVED) as key:
        winreg.SetValueEx(key, NAME, 0, winreg.REG_BINARY, struct.pack("<IQ", 2 if on else 3, when))
    for path in (_RUN, _APPROVED):
        for old in _OLD:
            try:
                with winreg.OpenKey(winreg.HKEY_CURRENT_USER, path, 0, winreg.KEY_SET_VALUE) as key:
                    winreg.DeleteValue(key, old)
            except OSError:
                pass
    if enabled() is not on:
        raise RuntimeError("o Windows não guardou a mudança")


if __name__ == "__main__":
    ask = sys.argv[1] if len(sys.argv) > 1 else "status"
    if ask in ("on", "off"):
        set_enabled(ask == "on")
    print("Iniciar com o Windows:", "ligado" if enabled() else "desligado")
