"""
core/a32_link.py - this computer's side of the link with the phone that is the
brain (the Android app in "Winee Android").

    The phone listens; this side finds it on the network, connects, offers its
    tools and runs what is asked. The memory and the Obsidian vault are kept the
    same on both: this side reads the phone, merges and writes the result to both.

MERGING
    Three-way, against what both had after the last sync, so whichever side
    changed something wins and nobody has to be "the master". Changed on both:
    the newer one stays, and a note page keeps the other as a "conflito" copy.
    A page removed on another computer goes to the vault's .trash here, unless it
    was changed here since; many at once are taken for an accident and put back.

WHO LISTENS, WHO SPEAKS
    The phone keeps the choice ("route") and tells this side when it changes.
    `mic` is a computer's id (core/device), cerebro or todos; `voice` is those or
    auto, which answers where it was heard. With several listening, this side
    claims what it also heard and says when it hears someone, so only one answers.

SECURITY
    Every frame is AES-256-GCM under a secret agreed on when pairing (see
    Link.java). Remote calls reach a fixed list of tools, never while the input
    lock is held, and files can only be looked at.
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import ipaddress
import json
import os
import queue
import re
import secrets
import socket
import struct
import threading
import time
from datetime import datetime
from pathlib import Path

PORT = 47631
current: "A32Link | None" = None      # the running link, for actions/onde_ouvir.py
from core.device import ID, NAME, WHERE       # noqa: E402

_BASE = Path(__file__).resolve().parent.parent / "memory" / "sync_a32.json"
_CATEGORIES = ("identity", "preferences", "projects", "relationships", "wishes", "notes")

# What the phone may ask of this computer. File deletion, sending messages as
# the user, writing code and long agents stay with whoever sits at the PC.
REMOTE_TOOLS = ("open_app", "computer_settings", "computer_control", "window_control",
                "browser_control", "youtube_music", "youtube_video", "video_player",
                "file_controller", "web_search")
_FILE_LOOKS = {"list", "read", "find", "largest", "disk_usage", "info"}


# ── merging: pure functions ───────────────────────────────────────────────────

def _value(entry):
    return entry.get("value") if isinstance(entry, dict) else entry


def _flat(memory: dict) -> dict:
    return {(c, k): e for c in _CATEGORIES for k, e in (memory.get(c) or {}).items()}


def _when(entry) -> float:
    if not isinstance(entry, dict):
        return 0.0
    if entry.get("ts"):
        return float(entry["ts"])
    try:
        return datetime.strptime(entry.get("updated", ""), "%Y-%m-%d").timestamp()
    except ValueError:
        return 0.0


def merge_memory(base: dict, here: dict, there: dict) -> dict:
    """The six categories merged; anything else in `here` is left alone."""
    b, h, t = _flat(base), _flat(here), _flat(there)
    out = {k: v for k, v in here.items() if k not in _CATEGORIES}
    out.update({c: {} for c in _CATEGORIES})
    for key in list(h) + [k for k in t if k not in h]:
        mine, other, was = h.get(key), t.get(key), b.get(key)
        if _value(mine) == _value(other):
            pick = mine
        elif _value(mine) == _value(was):
            pick = other
        elif _value(other) == _value(was):
            pick = mine
        elif mine is None or other is None:          # changed on one, forgotten on the other
            pick = mine or other
        else:
            pick = other if _when(other) > _when(mine) else mine
        if pick is not None:
            out[key[0]][key[1]] = pick
    return out


# Pages both sides write by themselves; their last common text is kept to merge by parts.
_LOG_PAGE = "Registro.md"
_PROJECT_PAGE = "02-Wiki/Projeto Winee.md"
MERGED_BY_PARTS = (_LOG_PAGE, _PROJECT_PAGE)


def _three(was, mine, other):
    """The side that changed, or None when both did."""
    if mine == other or other == was:
        return mine
    return other if mine == was else None


def _plus_new_lines(was: str, mine: str, other: str) -> str:
    known = set(was.splitlines()) | set(mine.splitlines())
    new = [line for line in other.splitlines() if line.strip() and line not in known]
    return mine.rstrip("\n") + "\n" + "".join(line + "\n" for line in new) if new else mine


def merge_page(path: str, was: str | None, mine: str, other: str) -> str | None:
    """One text for a page changed on both sides, or None when only a person can tell."""
    if was is None:
        return None
    if path == _LOG_PAGE:
        return _plus_new_lines(was, mine, other)
    if path == _PROJECT_PAGE:
        from core.vault import split_page
        parts = list(zip(split_page(was), split_page(mine), split_page(other)))
        head, tail = _three(*parts[0]), _three(*parts[2])
        if head is None or tail is None:
            return None
        # The memory section is written on this side; a line typed on the phone is kept.
        section = _three(*parts[1])
        return head + (section if section is not None else _plus_new_lines(*parts[1]) + "\n") + tail
    return None


def merge_files(base: dict, here: dict, there: dict, texts: dict | None = None) -> tuple[dict, dict, list]:
    """Each dict is path -> (mtime, text). Returns (write here, write there, gone here)."""
    to_here, to_there, gone = {}, {}, []
    for path in sorted(set(here) | set(there)):
        mine, other, was = here.get(path), there.get(path), base.get(path)
        if mine and other and mine[1] == other[1]:
            continue
        if other is None:
            to_there[path] = mine
        elif mine is None:
            if was is not None and _hash(other[1]) == was:
                gone.append(path)                    # removed here, untouched there
            else:
                to_here[path] = other
        elif _hash(mine[1]) == was:
            to_here[path] = other
        elif _hash(other[1]) == was:
            to_there[path] = mine
        elif (joined := merge_page(path, (texts or {}).get(path), mine[1], other[1])) is not None:
            to_here[path] = to_there[path] = (max(mine[0], other[0]), joined)
        else:
            new, old = (other, mine) if other[0] > mine[0] else (mine, other)
            copy = f"{path[:-3]} (conflito {datetime.now():%Y-%m-%d %H-%M}).md"
            to_here[path] = to_there[path] = new
            to_here[copy] = to_there[copy] = old
    return to_here, to_there, gone


def removed_elsewhere(base: dict, here: dict, there: dict) -> list:
    """Pages another computer removed: the same here as when both had them, and gone from the phone."""
    gone = [p for p in here if p not in there and p in base and _hash(here[p][1]) == base[p]]
    return [] if len(gone) > max(5, len(here) // 3) else gone


def _hash(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def safe_path(path: str) -> bool:
    return (path.endswith(".md") and not re.search(r'[\\:*?"<>|\x00-\x1f]', path)
            and all(p and not p.startswith(".") and p == p.strip() for p in path.split("/")))


# ── the wire ──────────────────────────────────────────────────────────────────

class _Wire:
    def __init__(self, host: str, timeout: float = 5.0):
        self.sock = socket.create_connection((host, PORT), timeout=timeout)
        self.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self._lock = threading.Lock()
        self._sent = self._received = 0
        self._aes = None

    def close(self) -> None:
        try:
            self.sock.close()
        except OSError:
            pass

    def _write(self, data: bytes) -> None:
        self.sock.sendall(struct.pack(">I", len(data)) + data)

    def _exactly(self, n: int) -> bytes:
        out = bytearray()
        while len(out) < n:
            part = self.sock.recv(min(65536, n - len(out)))
            if not part:
                raise ConnectionError("a conexão foi fechada")
            out += part
        return bytes(out)

    def _read(self) -> bytes:
        size = struct.unpack(">I", self._exactly(4))[0]
        if not 0 < size <= 32 * 1024 * 1024:
            raise ConnectionError("quadro inválido")
        return self._exactly(size)

    def greet(self, hello: dict, key_from) -> bool:
        """Exchange random numbers; key_from(salt) -> the 32-byte session key."""
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
        mine = secrets.token_bytes(16)
        self._write(json.dumps({"v": 1, "n": mine.hex(), **hello}).encode())
        answer = json.loads(self._read())
        if not answer.get("ok"):
            return False
        self._aes = AESGCM(key_from(mine + bytes.fromhex(answer["n"])))
        return True

    def send(self, message: dict) -> None:
        with self._lock:
            nonce = struct.pack(">IQ", 2, self._sent)
            self._sent += 1
            self._write(self._aes.encrypt(nonce, json.dumps(message, ensure_ascii=False).encode(), None))

    def receive(self) -> dict:
        data = self._read()
        nonce = struct.pack(">IQ", 1, self._received)
        self._received += 1
        return json.loads(self._aes.decrypt(nonce, data, None))


def _local_addresses() -> list[tuple[str, str]]:
    """(address, mac) of the interfaces that are up, no loopback."""
    import psutil
    up = {n for n, s in psutil.net_if_stats().items() if s.isup}
    out = []
    for name, addrs in psutil.net_if_addrs().items():
        ip = next((a.address for a in addrs if a.family == socket.AF_INET), "")
        mac = next((a.address for a in addrs if a.family == psutil.AF_LINK), "")
        if name in up and ip and not ip.startswith(("127.", "169.254.")):
            out.append((ip, mac))
    return out


def discover(wait: float = 1.5) -> list[str]:
    """Phones that answer on the local networks."""
    socks = []
    for ip, _mac in _local_addresses():
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
            s.bind((ip, 0))
            s.setblocking(False)
            s.sendto(b"WINEE?", ("255.255.255.255", PORT))
            socks.append(s)
        except OSError:
            s.close()
    found, end = [], time.monotonic() + wait
    while socks and time.monotonic() < end and not found:
        for s in socks:
            try:
                data, addr = s.recvfrom(64)
                if data == b"WINEE!" and addr[0] not in found:
                    found.append(addr[0])
            except OSError:
                pass
        time.sleep(0.05)
    for s in socks:
        s.close()
    return found


def scan(address: str) -> list[str]:
    """The phone in the neighbourhood of its last address. For when the router gave
    it another one and it is on a network that discover() does not reach."""
    from concurrent.futures import ThreadPoolExecutor
    ip = ipaddress.ip_address(address)
    if not ip.is_private or ip in ipaddress.ip_network("100.64.0.0/10"):
        return []

    def answers(host: str) -> str:
        try:
            socket.create_connection((host, PORT), timeout=0.5).close()
            return host
        except OSError:
            return ""
    hosts = [str(h) for h in ipaddress.ip_network(f"{address}/24", strict=False).hosts()]
    with ThreadPoolExecutor(32) as pool:
        return [h for h in pool.map(answers, hosts) if h]


_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"


def split_code(code: str) -> tuple[str, str]:
    """(secret part, phone's address) of the code on the phone's screen, or ('', '')."""
    code = re.sub(r"[^A-Z0-9]", "", (code or "").upper())
    if len(code) != 15 or any(c not in _ALPHABET for c in code):
        return "", ""
    number = 0
    for c in code[8:]:
        number = number * 32 + _ALPHABET.index(c)
    return code[:8], str(ipaddress.ip_address(number & 0xFFFFFFFF))


def _settings() -> dict:
    from core import gemini
    from memory.config_manager import get_gemini_key, get_user_name, get_voice
    return {"gemini": get_gemini_key() or "", "model": ",".join(gemini.LIVE_MODELS),
            "voice": get_voice(), "user": get_user_name()}


def pair(code: str) -> str:
    """Pair with the phone showing `code`. Returns a sentence for the user."""
    from cryptography.exceptions import InvalidTag
    from memory.config_manager import load_api_keys, update_config
    code, address = split_code(code)
    if not code:
        return "Esse código não está completo. São 15 letras e números, como aparecem no celular."
    reached = False
    for host in dict.fromkeys([address] + discover()):
        wire = None
        try:
            wire = _Wire(host)
            reached = True
            wire.sock.settimeout(20)
            if not wire.greet({"pair": True}, lambda salt: hashlib.pbkdf2_hmac(
                    "sha256", code.encode(), salt, 200_000, 32)):
                continue
            secret = secrets.token_bytes(32).hex()
            device = (load_api_keys().get("a32_link") or {}).get("id") or ID
            wire.send({"t": "pair", "id": device, "name": NAME, "key": secret,
                       "settings": _settings()})
            if wire.receive().get("t") == "paired":
                update_config(a32_link={"id": device, "key": secret, "addrs": [host]})
                return "Pronto, celular pareado."
        except (OSError, ConnectionError, InvalidTag, ValueError):
            pass
        finally:
            if wire:
                wire.close()
    if not reached:
        return "Não alcancei o celular. Confira se ele está no Wi-Fi de casa, com a Winee aberta."
    return "O código não foi aceito. Gere outro no celular e tente de novo."


# ── the link ──────────────────────────────────────────────────────────────────

class A32Link:
    """One thread that keeps this computer connected to the phone."""

    def __init__(self, registry, player=None, on_talking=None, log=print, host=None):
        """`host` (main.py) hears about the rest: brain_status(), brain_route(now),
        brain_claims() -> dict, brain_audio(pcm), brain_audio_end(), brain_audio_stop()."""
        self._registry = registry
        self._player = player
        self._host = host
        self.mic, self.voice = "todos", "auto"
        self.night = self.fury = False           # the phone's modes; kept while it is away
        self.hours = ""                          # when night mode comes by itself: "das 00:00 às 08:00"
        self._tokens = 0                         # this side's use, not told to the phone yet
        self._extra: queue.Queue = queue.Queue()
        self._routed = threading.Event()
        self._sound: queue.Queue = queue.Queue()
        self._on_talking = on_talking or (lambda on: None)
        self._log = log
        self._wire: _Wire | None = None
        self._snapshot = None
        self._applied = None
        self._answer = threading.Event()
        self._sync_now = threading.Event()
        self._asked: dict[int, queue.Queue] = {}
        self._asks = 0
        self.connected = False

    # -- who listens, who speaks ------------------------------------------------

    @property
    def mic_elsewhere(self) -> bool:
        """Only another device listens. Without the phone this never holds."""
        return self.connected and self.mic not in ("todos", ID)

    def voice_goes(self) -> tuple[bool, bool]:
        """(here, through the phone) for something this side says. The phone passes it on to another computer."""
        if not self.connected or self.voice in ("auto", ID):
            return True, False
        return self.voice == "todos", True

    def set_route(self, mic: str = "", voice: str = "") -> bool:
        """Ask the phone to change it. True once it confirmed."""
        wire = self._wire
        if not self.connected or wire is None:
            return False
        self._routed.clear()
        wire.send({"t": "set_route", "mic": mic, "voice": voice})
        return (self._routed.wait(4) and mic in ("", self.mic) and voice in ("", self.voice))

    def where(self) -> dict:
        """What is really on, on both sides, and where an answer is heard."""
        here = "ligado" if self._tell("brain_hears") else "desligado"
        if not self.connected:
            return {f"microfone_{ID}": here, "microfone_cerebro": "desconectado", "resposta": f"so neste computador ({NAME})"}
        there = self.ask("estado", {}, timeout=5)
        return {f"microfone_{ID}": here,
                "microfone_cerebro": {"on": "ligado", "off": "desligado"}.get(there.strip(), "nao respondeu"),
                "resposta": f"no aparelho que ouviu o pedido (agora, {NAME})" if self.voice == "auto"
                else "so no " + WHERE.get(self.voice, self.voice) if self.voice != "todos" else WHERE["todos"]}

    def ask(self, name: str, args: dict, timeout: float = 15) -> str:
        """Run a command on the phone and wait for what it says."""
        from core import outcome
        wire = self._wire
        if not self.connected or wire is None:
            return outcome.failed(name, "the phone is not connected")
        self._asks += 1
        n, answer = self._asks, queue.Queue(1)
        self._asked[n] = answer
        try:
            wire.send({"t": "call", "id": n, "name": name, "args": args})
            return answer.get(timeout=timeout)
        except queue.Empty:
            return outcome.unverified(name, "the phone did not answer")
        finally:
            self._asked.pop(n, None)

    def last_sentence(self) -> bytes:
        """16 kHz int16: what was last said to this computer, for the phone to tell whose voice it is."""
        return self._tell("brain_sentence") or b""

    def speaking(self, on: bool) -> None:
        """This side began or ended speaking aloud. Never blocks."""
        self._extra.put({"t": "speaking", "on": bool(on)})

    def heard(self, on_for: float) -> None:
        """Someone is heard here, with the microphone on for so long. Never blocks."""
        self._extra.put({"t": "voice", "age": round(on_for, 1)})

    def used(self, tokens: int) -> None:
        """What an answer here cost. The phone adds it up; while it is away it waits here."""
        self._tokens += int(tokens)
        self._extra.put(None)

    def _send_extra(self) -> None:
        while True:
            m, wire = self._extra.get(), self._wire
            if wire is None:
                continue
            try:
                if m is not None:
                    wire.send(m)
                n = self._tokens
                if n:
                    wire.send({"t": "used", "tokens": n})
                    self._tokens -= n
            except Exception as e:
                print(f"[A32] not sent: {type(e).__name__}: {e}")

    def sound(self, pcm: bytes) -> None:
        """24 kHz int16 speech for the phone's speaker. Never blocks."""
        self._sound.put(pcm)

    def sound_end(self) -> None:
        self._sound.put(b"")

    def sound_stop(self) -> None:
        try:
            while True:
                self._sound.get_nowait()
        except queue.Empty:
            pass
        self._sound.put(None)

    def _send_sound(self) -> None:
        while True:
            pcm, wire = self._sound.get(), self._wire
            if wire is None:
                continue
            try:
                wire.send({"t": "audio_stop"} if pcm is None else {"t": "audio_end"} if not pcm else
                          {"t": "audio", "d": base64.b64encode(pcm).decode()})
            except Exception as e:
                print(f"[A32] sound not sent: {e}")

    def _tell(self, what: str, *args):
        try:
            return getattr(self._host, what)(*args) if self._host is not None else None
        except Exception as e:
            print(f"[A32] {what}: {type(e).__name__}: {e}")
            return None

    def start(self) -> None:
        global current
        current = self
        threading.Thread(target=self._send_sound, daemon=True, name="A32Sound").start()
        threading.Thread(target=self._send_extra, daemon=True, name="A32Extra").start()
        threading.Thread(target=self._loop, daemon=True, name="A32Link").start()

    # -- connecting ------------------------------------------------------------

    def _loop(self) -> None:
        from memory.config_manager import load_api_keys
        misses = 0
        while True:
            try:
                cfg = load_api_keys().get("a32_link") or {}
                if cfg.get("key"):
                    known = list(cfg.get("addrs") or [])
                    misses += 1
                    if misses % 20 == 3 and known:
                        known += scan(known[0])
                    for host in dict.fromkeys(known + discover()):
                        if self._talk(host, cfg):
                            misses = 0
                            break
            except Exception as e:
                print(f"[A32] {type(e).__name__}: {e}")
            time.sleep(8)

    def _talk(self, host: str, cfg: dict) -> bool:
        secret = bytes.fromhex(cfg["key"])
        try:
            wire = _Wire(host, 3.0)
        except OSError:
            return False
        try:
            wire.sock.settimeout(15)
            if not wire.greet({"id": cfg["id"]},
                              lambda salt: hmac.new(secret, salt, hashlib.sha256).digest()):
                return False
            local = wire.sock.getsockname()[0]
            mac = next((m for ip, m in _local_addresses() if ip == local), "")
            from core.about import version
            wire.send({"t": "hello", "name": NAME, "mac": mac, "version": version(),
                       "tools": self._declarations(), "settings": _settings()})
            hello = wire.receive()
            addrs = [host] + [a for a in hello.get("addrs", []) if a != host]
            if addrs != cfg.get("addrs"):
                from memory.config_manager import update_config
                update_config(a32_link={**cfg, "addrs": addrs})
            self._wire, self.connected = wire, True
            self._tell("brain_status")
            self._log("SYS: Conectada ao cérebro no celular.")
            wire.sock.settimeout(40)
            stop = threading.Event()
            threading.Thread(target=self._keep, args=(wire, stop), daemon=True, name="A32Sync").start()
            try:
                while True:
                    self._receive(wire, wire.receive())
            finally:
                stop.set()
        except Exception as e:                      # any broken link: try again later
            print(f"[A32] {type(e).__name__}: {e}")
            return self.connected
        finally:
            wire.close()
            if self.connected:
                self.connected = False
                self._on_talking(False)
                self._tell("brain_status")
                self._log("SYS: Celular desconectado — tentando de novo.")
            self._wire = None

    def _receive(self, wire: _Wire, m: dict) -> None:
        kind = m.get("t")
        if kind == "call":
            threading.Thread(target=self._run, args=(wire, m), daemon=True, name="A32Call").start()
        elif kind == "talking":
            self._on_talking(bool(m.get("on")))
        elif kind == "route":
            self.mic, self.voice = str(m.get("mic") or "todos"), str(m.get("voice") or "auto")
            self.night, self.fury = bool(m.get("night")), bool(m.get("fury"))
            self.hours = str(m.get("hours") or "")
            self._routed.set()
            self._tell("brain_route", bool(m.get("now")))
        elif kind == "heard":
            wire.send({"t": "mine", **(self._tell("brain_claims") or {"on": False})})
        elif kind == "audio":
            self._tell("brain_audio", base64.b64decode(m.get("d") or ""))
        elif kind in ("audio_end", "audio_stop"):
            self._tell(f"brain_{kind}")
        elif kind == "stop":
            self._tell("brain_stop")
        elif kind == "stop_heard":
            self._tell("brain_stop_heard")
        elif kind == "result":
            answer = self._asked.get(m.get("id"))
            if answer is not None:
                answer.put(str(m.get("result")))
        elif kind == "changed":
            self._sync_now.set()
        elif kind == "snapshot":
            self._snapshot = m
            self._answer.set()
        elif kind == "applied":
            self._applied = bool(m.get("ok"))
            self._answer.set()

    # -- tools -----------------------------------------------------------------

    def _declarations(self) -> list[dict]:
        from core.action_loader import strip_meta
        return [d for d in strip_meta(self._registry.get_tool_declarations())
                if d.get("name") in REMOTE_TOOLS] + [{
                    "name": "system_status",
                    "description": "CPU, RAM, GPU, disks and uptime of this computer.",
                    "parameters": {"type": "OBJECT", "properties": {}}}, {
                    "name": "microphone",
                    "description": "Turns the microphone of this computer's own assistant on or off.",
                    "parameters": {"type": "OBJECT", "properties": {
                        "state": {"type": "STRING", "description": "on | off | status (only tells)"}},
                        "required": ["state"]}}]

    def _run(self, wire: _Wire, m: dict) -> None:
        name, args = str(m.get("name")), dict(m.get("args") or {})
        try:
            result = self._execute(name, args)
        except Exception as e:
            result = f"status=failed action={name} reason=\"{type(e).__name__}: {e}\""
        self._log(f"SYS: Pedido do celular: {name}.")
        try:
            wire.send({"t": "result", "id": m.get("id"), "result": str(result)[:12000]})
        except Exception as e:
            print(f"[A32] result not sent: {e}")

    def _execute(self, name: str, args: dict) -> str:
        from core import inputlock, outcome
        if inputlock.held():
            return outcome.failed(name, "this computer is locked")
        if name == "pin":                    # what the user said there while core/confirm waits; no model can send it
            from core import confirm
            return confirm.hear(str(args.get("text", ""))) or "none"
        if name == "system_status":
            from actions.system_monitor import get_system_status
            return json.dumps(get_system_status())
        if name == "microphone":
            state = str(args.get("state", "")).lower().strip()
            if state == "status":
                return outcome.done(name, microphone="on" if self._tell("brain_hears") else "off")
            if state not in ("on", "off"):
                return outcome.failed(name, "state is on, off or status")
            if state == "on" and self.mic_elsewhere:
                return outcome.done(name, state="on") if self.set_route("todos") else outcome.failed(
                    name, "the phone did not confirm")
            self._tell("brain_mic", state == "on")
            return outcome.done(name, state=state)
        if name not in REMOTE_TOOLS or not self._registry.has(name):
            return outcome.failed(name, "not available from the phone")
        if name == "file_controller" and str(args.get("action", "")).lower().strip() not in _FILE_LOOKS:
            return outcome.failed(name, "from the phone, files can only be listed, found and read; "
                                        "changing them has to be asked at the computer")
        return self._registry.run(name, args, {"player": self._player, "speak": None,
                                               "response": None, "session_memory": None})

    # -- memory and vault ------------------------------------------------------

    def _keep(self, wire: _Wire, stop: threading.Event) -> None:
        """Ping, and sync at once, when the phone says so, and when this side changes."""
        last, ping = None, 0.0
        while not stop.is_set():
            try:
                if time.monotonic() - ping > 15:
                    wire.send({"t": "ping"})
                    ping = time.monotonic()
                state = self._fingerprint()
                if self._sync_now.is_set() or state != last:
                    self._sync_now.clear()
                    if self.sync(wire):
                        last = self._fingerprint()
            except Exception as e:
                print(f"[A32] sync: {type(e).__name__}: {e}")
            self._sync_now.wait(5) if not stop.is_set() else None

    @staticmethod
    def _files() -> dict:
        from core import vault
        base = vault.root()
        if base is None:
            raise FileNotFoundError("a pasta Minhas Memórias não foi encontrada")
        out = {}
        for p in vault.all_pages():
            rel = p.relative_to(base).as_posix()
            if safe_path(rel) and p.stat().st_size < 1_000_000:
                out[rel] = (int(p.stat().st_mtime),
                            p.read_bytes().decode("utf-8-sig", "replace").replace("\r\n", "\n"))
        return out

    def _fingerprint(self) -> str:
        from memory.memory_manager import read_strict
        memory = {f"{c}/{k}": _value(e) for (c, k), e in _flat(read_strict()).items()}
        files = {p: t for p, (_m, t) in self._files().items()}
        return _hash(json.dumps([memory, files], sort_keys=True, ensure_ascii=False))

    def _ask(self, wire: _Wire, message: dict) -> None:
        self._answer.clear()
        wire.send(message)
        if not self._answer.wait(20):
            raise TimeoutError("o celular não respondeu à sincronização")

    def sync(self, wire: _Wire) -> bool:
        from core import vault
        from memory import memory_manager
        self._ask(wire, {"t": "pull"})
        snap = self._snapshot
        try:
            base = json.loads(_BASE.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            base = {}
        if base.get("store") != snap["store"]:
            base = {}                    # a new or wiped phone: nothing counts as removed
        there = {f["path"]: (int(f["mtime"]), f["text"].replace("\r\n", "\n"))
                 for f in snap["files"] if safe_path(f["path"])}
        for prefix in snap.get("removed") or []:       # a profile erased on the phone
            if re.fullmatch(rf"{vault.PROFILES}/[^/\\:.]+/", prefix) and (vault.root() / prefix).is_dir():
                bin_ = vault.root() / ".trash"
                bin_.mkdir(exist_ok=True)
                os.replace(vault.root() / prefix, bin_ / f"{prefix.split('/')[1]} {datetime.now():%Y-%m-%d %H-%M-%S}")
        mine = self._files()
        if not mine and there:
            base = {}                    # an emptied folder is an accident, not a decision
        trash = removed_elsewhere(base.get("files") or {}, mine, there)
        for path in trash:
            del mine[path]
        to_here, to_there, gone = merge_files(base.get("files") or {}, mine, there,
                                                base.get("texts"))

        # The phone first: if it changed meanwhile it refuses, and nothing was written here.
        here = memory_manager.read_strict()
        merged = merge_memory(base.get("memory") or {}, here, snap["memory"])
        shared = {c: merged[c] for c in _CATEGORIES}
        self._ask(wire, {"t": "push", "rev": snap["rev"], "memory": shared, "deleted": gone,
                         "files": [{"path": p, "mtime": m, "text": t} for p, (m, t) in to_there.items()]})
        if not self._applied:
            self._sync_now.set()
            return False

        folder = vault.root()
        for path in trash:
            page, bin_ = folder / path, folder / ".trash"
            if page.is_file() and _hash(page.read_bytes().decode("utf-8-sig", "replace").replace("\r\n", "\n")) == base["files"][path]:
                bin_.mkdir(exist_ok=True)
                os.replace(page, bin_ / f"{page.stem} {datetime.now():%Y-%m-%d %H-%M-%S}.md")
        for path, (mtime, text) in to_here.items():
            target = folder / path
            target.parent.mkdir(parents=True, exist_ok=True)
            newline = "\r\n" if target.is_file() and b"\r\n" in target.read_bytes() else "\n"
            vault._write(target, text, newline)
            os.utime(target, (mtime, mtime))
        if _flat(shared) != _flat(here):
            memory_manager.apply_merge(lambda now: merge_memory(here, now, shared))

        files = {p: t for p, (_m, t) in there.items() if p not in gone}
        files.update({p: t for p, (_m, t) in to_there.items()})
        files.update({p: t for p, (_m, t) in to_here.items()})
        vault._write(_BASE, json.dumps({"store": snap["store"], "memory": shared,
                                        "files": {p: _hash(t) for p, t in files.items()},
                                        "texts": {p: files[p] for p in MERGED_BY_PARTS if p in files}},
                                       ensure_ascii=False), "\n")
        if to_here or to_there or gone or trash or _flat(shared) != _flat(here):
            self._log("SYS: Minhas Memórias sincronizadas com o celular.")
        return True
