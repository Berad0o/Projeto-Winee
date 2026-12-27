"""
actions/youtube_music.py - YouTube Music, in the tab the user already has open.

HOW IT REACHES THE PAGE
    Chrome and Edge describe their windows and the page on screen to Windows'
    accessibility interface (UI Automation). The player bar of YouTube Music is
    in there: its buttons, what each one is set to, and the title being played.
    So this presses the page's own buttons in the user's own browser, signed in
    as they are - no second browser, no key presses sent to whatever has focus -
    and then reads the bar again to see whether it changed.

WHAT IT TOUCHES
    Only the tab whose title says "YouTube Music". When another tab is in front
    in that window, the music tab is brought forward for the moment it takes and
    the other one is put back.
"""
from __future__ import annotations

import platform
import re
import time
import webbrowser

from core import outcome

if platform.system() != "Windows":
    raise ImportError("youtube_music needs Windows")

_NAME = "youtube_music"
_MARK = "YouTube Music"
_HOME = "https://music.youtube.com/"
_BROWSERS = ("chrome.exe", "msedge.exe", "brave.exe", "opera.exe", "vivaldi.exe")

# The page's own labels, Portuguese and English.
_BAR = ("Barra do player", "Player bar")
_PLAY = ("Tocar", "Reproduzir", "Play")
_PAUSE = ("Pausar", "Pause")
_NEXT = ("Avançar", "Próxima", "Next")
_PREV = ("Anterior", "Previous")
_LIKE = ('Marcar como "Gostei"', "Marcar como “Gostei”", "Gostei", "Like")
_DISLIKE = ('Marcar como "Não gostei"', "Marcar como “Não gostei”", "Não gostei", "Dislike")
_MORE = ("Mais controles do player", "More player controls")
_SHUFFLE = ("Ordem aleatória", "Shuffle")
_LEAVE = ("Sair", "Leave")
_REPEAT = re.compile(r"^(repeti|repeat)", re.I)
_CLOCK = re.compile(r"^\s*(\d+(?::\d\d)+)\s*/\s*(\d+(?::\d\d)+)\s*$")


class _Problem(Exception):
    """Something the user can be told, in words."""


# ── UI Automation ─────────────────────────────────────────────────────────────

def _automation():
    import comtypes
    import comtypes.client
    try:
        comtypes.CoInitialize()          # this is a worker thread
    except OSError:
        pass
    comtypes.client.GetModule("UIAutomationCore.dll")
    from comtypes.gen import UIAutomationClient as uia
    return comtypes.client.CreateObject(uia.CUIAutomation, interface=uia.IUIAutomation), uia


class _Music:
    """The YouTube Music tab: found, brought forward, read and pressed."""

    def __init__(self):
        self.auto, self.uia = _automation()
        self.hwnd = 0
        self.window = None
        self.tab = None
        self._before = None

    # finding ------------------------------------------------------------------

    def _all(self, root, kind: str) -> list:
        cond = self.auto.CreatePropertyCondition(
            self.uia.UIA_ControlTypePropertyId, getattr(self.uia, f"UIA_{kind}ControlTypeId"))
        found = root.FindAll(self.uia.TreeScope_Descendants, cond)
        return [found.GetElement(i) for i in range(found.Length)]

    def find(self) -> bool:
        import win32gui
        windows: list[int] = []

        def _each(hwnd, _):
            if (win32gui.IsWindowVisible(hwnd) and win32gui.GetWindowText(hwnd)
                    and win32gui.GetClassName(hwnd) == "Chrome_WidgetWin_1"
                    and _process(hwnd) in _BROWSERS):
                windows.append(hwnd)
        win32gui.EnumWindows(_each, None)
        windows.sort(key=lambda h: _MARK not in win32gui.GetWindowText(h))
        for hwnd in windows:
            try:
                root = self.auto.ElementFromHandle(hwnd)
                tabs = self._all(root, "TabItem")
                tab = next((t for t in tabs if _MARK in (t.CurrentName or "")), None)
            except Exception:
                continue
            # Installed as an app, the window has no tabs at all.
            if tab is not None or (not tabs and _MARK in win32gui.GetWindowText(hwnd)):
                self.hwnd, self.window, self.tab = hwnd, root, tab
                return True
        return False

    def __enter__(self):
        return self

    def show_tab(self) -> None:
        """Bring the music tab forward inside its window, remembering which was."""
        if self.tab is None or self._selected(self.tab):
            return
        self._before = next((t for t in self._all(self.window, "TabItem")
                             if self._selected(t)), None)
        self._select(self.tab)

    def __exit__(self, *_exc):
        if self._before is not None:
            try:
                self._select(self._before)
            except Exception:
                pass
        return False

    def keep_tab(self) -> None:
        self._before = None

    def _pattern(self, el, name: str):
        ptr = el.GetCurrentPattern(getattr(self.uia, f"UIA_{name}PatternId"))
        return ptr.QueryInterface(getattr(self.uia, f"IUIAutomation{name}Pattern")) if ptr else None

    def _selected(self, tab) -> bool:
        p = self._pattern(tab, "SelectionItem")
        return bool(p and p.CurrentIsSelected)

    def _select(self, tab) -> None:
        p = self._pattern(tab, "SelectionItem")
        if p:
            p.Select()

    # the player bar -----------------------------------------------------------

    def bar(self, wait: float = 4.0):
        """The player bar. A page that was not being read takes a moment to appear."""
        end = time.monotonic() + wait
        while True:
            for name in _BAR:
                cond = self.auto.CreatePropertyCondition(self.uia.UIA_NamePropertyId, name)
                el = self.window.FindFirst(self.uia.TreeScope_Descendants, cond)
                if el and self._buttons(el, _PLAY + _PAUSE):
                    return el
            if time.monotonic() > end:
                raise _Problem("the YouTube Music tab is open but its player is not visible; "
                               "nothing may be playing yet, or the window is minimised")
            time.sleep(0.25)

    def _buttons(self, bar, names) -> list:
        return [b for b in self._all(bar, "Button") if (b.CurrentName or "").strip() in names]

    def button(self, names, wait: float = 0.0):
        end = time.monotonic() + wait
        while True:
            found = self._buttons(self.bar(), names)
            if found:
                return found[-1]
            if time.monotonic() >= end:
                raise _Problem(f"the player has no '{names[0]}' button right now")
            time.sleep(0.2)

    def press(self, el) -> None:
        for name, call in (("Invoke", "Invoke"), ("Toggle", "Toggle"),
                           ("LegacyIAccessible", "DoDefaultAction")):
            p = self._pattern(el, name)
            if p:
                getattr(p, call)()
                return
        raise _Problem("that button cannot be pressed from outside the browser")

    def toggled(self, el) -> bool:
        p = self._pattern(el, "Toggle")
        return bool(p and p.CurrentToggleState == 1)

    def playing(self) -> bool:
        return bool(self._buttons(self.bar(), _PAUSE))

    def track(self) -> dict:
        bar = self.bar()
        texts = [(t.CurrentName or "").strip() for t in self._all(bar, "Text")]
        at = next((i for i, t in enumerate(texts) if _CLOCK.match(t)), None)
        clock = _CLOCK.match(texts[at]) if at is not None else None
        words = [t for t in texts[(at + 1 if at is not None else 0):] if t and t != "•"]
        links = [(a.CurrentName or "").strip() for a in self._all(bar, "Hyperlink")]
        links = [a for a in links if a]
        return {"title": words[0] if words else "", "artist": links[0] if links else "",
                "position": clock.group(1) if clock else "",
                "length": clock.group(2) if clock else ""}

    def more(self, names=None, match=None):
        """A control that a narrow window keeps behind "More player controls".
        Returns (element, close) - call close() when finished with it."""
        def _look():
            for b in self._all(self.bar(), "Button"):
                n = (b.CurrentName or "").strip()
                if (names and n in names) or (match and match.search(n)):
                    return b
            return None

        found = _look()
        if found:
            return found, lambda: None
        opener = None
        for b in self._buttons(self.bar(), _MORE):
            opener = self._pattern(b, "ExpandCollapse") or opener
        if opener is None:
            raise _Problem("the player does not show that control")
        opener.Expand()

        def _close():
            try:
                opener.Collapse()
            except Exception:
                pass
        end = time.monotonic() + 2.0
        while time.monotonic() < end:
            time.sleep(0.15)
            found = _look()
            if found:
                return found, _close
        _close()
        raise _Problem("the player does not show that control")

    def until(self, test, wait: float = 3.0) -> bool:
        end = time.monotonic() + wait
        while time.monotonic() < end:
            try:
                if test():
                    return True
            except Exception:
                pass                     # the bar is redrawn while a track changes
            time.sleep(0.2)
        return False

    # going to an address in the same tab ---------------------------------------

    def go(self, url: str) -> None:
        """Load an address in the music tab itself, so there is never a second
        tab playing on top of the first."""
        import win32api
        import win32con
        import win32gui
        try:
            if self.playing():
                # A paused page does not ask "leave this site?".
                self.press(self.button(_PAUSE))
                self.until(lambda: not self.playing(), 1.5)
        except _Problem:
            pass
        if win32gui.IsIconic(self.hwnd):
            win32gui.ShowWindow(self.hwnd, win32con.SW_RESTORE)
        box = next((e for e in self._all(self.window, "Edit")
                    if "Omnibox" in (e.CurrentClassName or "")), None)
        if box is None:
            raise _Problem("the browser's address bar was not found")
        previous = win32gui.GetForegroundWindow()
        try:
            win32gui.SetForegroundWindow(self.hwnd)
        except Exception:
            pass                         # SetFocus below brings it forward too
        box.SetFocus()
        self._pattern(box, "Value").SetValue(url)
        time.sleep(0.15)
        focused = self.auto.GetFocusedElement()
        if (win32gui.GetForegroundWindow() != self.hwnd
                or not focused or not self.auto.CompareElements(focused, box)):
            raise _Problem("Windows did not let the browser come to the front")
        win32api.keybd_event(win32con.VK_RETURN, 0, 0, 0)
        win32api.keybd_event(win32con.VK_RETURN, 0, win32con.KEYEVENTF_KEYUP, 0)
        time.sleep(0.6)
        for b in self._all(self.window, "Button"):
            if (b.CurrentName or "").strip() in _LEAVE and "MdTextButton" in (b.CurrentClassName or ""):
                self.press(b)
                break
        if previous and previous != self.hwnd:
            try:
                win32gui.SetForegroundWindow(previous)
            except Exception:
                pass


def _process(hwnd: int) -> str:
    try:
        import psutil
        import win32process
        return psutil.Process(win32process.GetWindowThreadProcessId(hwnd)[1]).name().lower()
    except Exception:
        return ""


def _open_new(url: str) -> None:
    """No music tab yet: a new one, in a browser that is already running."""
    import subprocess
    import psutil
    for p in psutil.process_iter(["name", "exe"]):
        if (p.info["name"] or "").lower() == "chrome.exe" and p.info["exe"]:
            subprocess.Popen([p.info["exe"], url])
            return
    webbrowser.open(url)


# ── the catalogue ─────────────────────────────────────────────────────────────

def _search(query: str) -> dict | None:
    """The first song YouTube Music itself lists for these words."""
    import requests
    reply = requests.post(
        "https://music.youtube.com/youtubei/v1/search?prettyPrint=false",
        json={"context": {"client": {"clientName": "WEB_REMIX", "hl": "pt", "gl": "BR",
                                     "clientVersion": "1.20250101.01.00"}},
              "query": query, "params": "EgWKAQIIAWoKEAkQBRAKEAMQBA=="},      # songs only
        headers={"User-Agent": "Mozilla/5.0", "Origin": "https://music.youtube.com"}, timeout=10)
    reply.raise_for_status()

    def _items(node):
        if isinstance(node, dict):
            if "musicResponsiveListItemRenderer" in node:
                yield node["musicResponsiveListItemRenderer"]
            else:
                for value in node.values():
                    yield from _items(value)
        elif isinstance(node, list):
            for value in node:
                yield from _items(value)

    for item in _items(reply.json()):
        video = (item.get("playlistItemData") or {}).get("videoId")
        columns = ["".join(run.get("text", "") for run in
                           ((c.get("musicResponsiveListItemFlexColumnRenderer") or {})
                            .get("text") or {}).get("runs", []))
                   for c in item.get("flexColumns", [])]
        if video and columns and columns[0]:
            artist = columns[1].split(" • ")[0] if len(columns) > 1 else ""
            return {"id": video, "title": columns[0], "artist": artist}
    return None


# ── what can be asked ─────────────────────────────────────────────────────────

def _load(url: str, wanted: dict | None) -> str:
    """Play an address and wait until the player says it is playing."""
    with _Music() as m:
        old = {}
        if m.find():
            m.show_tab()
            m.keep_tab()
            try:
                old = m.track()
            except _Problem:
                pass
            m.go(url)
        else:
            _open_new(url)
            if not m.until(m.find, 12):
                return outcome.unverified(_NAME, "the browser was asked to open YouTube Music "
                                          "but its tab did not appear")

        def _arrived() -> bool:
            now = m.track()
            if not now["title"]:
                return False
            if wanted:
                return now["title"].casefold() == wanted["title"].casefold()
            return now["title"] != old.get("title") or m.playing()

        there = m.until(_arrived, 15)
        if there and not m.until(m.playing, 4):
            m.press(m.button(_PLAY))     # the browser held autoplay back
        if there and m.until(m.playing, 4):
            now = m.track()
            return outcome.done(_NAME, playing=True, title=now["title"], artist=now["artist"])
        asked = f"{wanted['title']} - {wanted['artist']}" if wanted else url
        return outcome.unverified(_NAME, "the page was opened but playback was not seen to start",
                                  asked_for=asked)


def _play(params: dict) -> str:
    query = str(params.get("query") or "").strip()
    if not query:
        return _transport("resume")
    song = _search(query)
    if not song:
        return outcome.failed(_NAME, "YouTube Music has no song for those words", query=query)
    # RDAMVM = the song's own radio, so similar music follows it.
    return _load(f"{_HOME}watch?v={song['id']}&list=RDAMVM{song['id']}", song)


def _transport(action: str) -> str:
    with _Music() as m:
        if not m.find():
            raise _Problem("YouTube Music is not open in the browser")
        m.show_tab()
        before = m.track()
        if action in ("pause", "resume"):
            want = action == "resume"
            if m.playing() == want:
                return outcome.done(_NAME, already=True, playing=want, title=before["title"])
            m.press(m.button(_PLAY if want else _PAUSE))
            if m.until(lambda: m.playing() == want):
                return outcome.done(_NAME, playing=want, title=before["title"], artist=before["artist"])
            return outcome.unverified(_NAME, "the button was pressed but the player did not change")
        m.press(m.button(_NEXT if action == "next" else _PREV))
        if m.until(lambda: m.track()["title"] not in ("", before["title"]), 6):
            time.sleep(0.3)
            now = m.track()
            return outcome.done(_NAME, title=now["title"], artist=now["artist"])
        if action == "previous":
            return outcome.done(_NAME, restarted=True, title=before["title"],
                                note="same song from its beginning; ask again for the one before it")
        return outcome.unverified(_NAME, "next was pressed but the song did not change")


def _now(_params: dict) -> str:
    with _Music() as m:
        if not m.find():
            raise _Problem("YouTube Music is not open in the browser")
        m.show_tab()
        t = m.track()
        return outcome.done(_NAME, playing=m.playing(), title=t["title"], artist=t["artist"],
                            position=t["position"], length=t["length"],
                            liked=m.toggled(m.button(_LIKE)))


def _rate(action: str) -> str:
    names = _DISLIKE if action == "dislike" else _LIKE
    want = action != "remove_like"
    with _Music() as m:
        if not m.find():
            raise _Problem("YouTube Music is not open in the browser")
        m.show_tab()
        title = m.track()["title"]
        if m.toggled(m.button(names)) == want:
            return outcome.done(_NAME, already=True, title=title)
        m.press(m.button(names))
        # A disliked song is skipped, which is its own confirmation.
        if m.until(lambda: m.track()["title"] != title or m.toggled(m.button(names)) == want):
            return outcome.done(_NAME, rating=action, title=title)
        return outcome.unverified(_NAME, "the button was pressed but it did not change", title=title)


def _shuffle(_params: dict) -> str:
    with _Music() as m:
        if not m.find():
            raise _Problem("YouTube Music is not open in the browser")
        m.show_tab()
        button, close = m.more(names=_SHUFFLE)
        try:
            m.press(button)
        finally:
            close()
        # The page gives this button no state: it reorders the queue each time.
        return outcome.unverified(_NAME, "shuffle was pressed; the page does not show its state")


def _repeat_mode(name: str) -> str:
    n = name.casefold()
    if "desativ" in n or "off" in n:
        return "off"
    return "one" if re.search(r"\b(1|uma?|one|once)\b", n) else "all"


def _repeat(params: dict) -> str:
    want = str(params.get("mode") or "one").strip().lower()
    if want not in ("off", "all", "one"):
        return outcome.failed(_NAME, "repeat is off, all or one", mode=want)
    with _Music() as m:
        if not m.find():
            raise _Problem("YouTube Music is not open in the browser")
        m.show_tab()
        button, close = m.more(match=_REPEAT)
        try:
            for _ in range(3):
                name = button.CurrentName or ""
                if _repeat_mode(name) == want:
                    return outcome.done(_NAME, repeat=want)
                m.press(button)
                time.sleep(0.4)
                button, _again = m.more(match=_REPEAT)
            if _repeat_mode(button.CurrentName or "") == want:
                return outcome.done(_NAME, repeat=want)
        finally:
            close()
        return outcome.unverified(_NAME, "repeat was pressed but did not reach that mode", mode=want)


def _volume(params: dict) -> str:
    """The page ignores a volume set from outside, so this is the browser's own
    level in Windows - every tab of it, which the answer says."""
    try:
        level = max(0, min(100, int(float(params.get("level")))))
    except (TypeError, ValueError):
        return outcome.failed(_NAME, "volume needs a level from 0 to 100")
    from actions.window_control import _app_volume
    with _Music() as m:
        if not m.find():
            raise _Problem("YouTube Music is not open in the browser")
        browser = _process(m.hwnd).removesuffix(".exe")
    return _app_volume(browser, level)


_ACTIONS = {
    "play": _play,
    "play_liked": lambda _p: _load(f"{_HOME}watch?list=LM", None),
    "pause": lambda _p: _transport("pause"),
    "resume": lambda _p: _transport("resume"),
    "next": lambda _p: _transport("next"),
    "previous": lambda _p: _transport("previous"),
    "now_playing": _now,
    "like": lambda _p: _rate("like"),
    "remove_like": lambda _p: _rate("remove_like"),
    "dislike": lambda _p: _rate("dislike"),
    "shuffle": _shuffle,
    "repeat": _repeat,
    "volume": _volume,
}


def youtube_music(parameters: dict, player=None, **_ctx) -> str:
    params = parameters or {}
    action = str(params.get("action") or ("play" if params.get("query") else "now_playing")).lower().strip()
    run = _ACTIONS.get(action)
    if run is None:
        return outcome.failed(_NAME, f"unknown action; use one of {', '.join(_ACTIONS)}")
    try:
        result = run(params)
    except _Problem as e:
        result = outcome.failed(_NAME, str(e), asked=action)
    except Exception as e:
        result = outcome.failed(_NAME, f"{type(e).__name__}: {e}"[:160], asked=action)
    print(f"[YouTubeMusic] {action}: {result[:160]}")
    return result


TOOL = {
    "name": _NAME,
    "description": (
        "Controls YouTube Music (songs, artists) in the user's own browser tab: play a song or "
        "artist by name, their liked songs, pause, resume, next, previous, what is playing, like, "
        "dislike, shuffle, repeat, volume (of the browser that plays it). Use this for MUSIC unless the user names "
        "another player; youtube_video is for videos."
    ),
    "parameters": {
        "type": "OBJECT",
        "properties": {
            "action": {
                "type": "STRING",
                "description": " | ".join(_ACTIONS),
            },
            "query": {
                "type": "STRING",
                "description": "play: song and/or artist, in the original spelling (do not translate)",
            },
            "mode": {"type": "STRING", "description": "repeat: off | all | one"},
            "level": {"type": "NUMBER", "description": "volume: 0 to 100"},
        },
        "required": ["action"],
    },
    "handler": youtube_music,
}
