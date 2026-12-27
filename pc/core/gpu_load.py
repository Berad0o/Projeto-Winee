"""
core/gpu_load.py - how busy the graphics card is on Windows, whatever its brand.

NVML only knows NVIDIA. Windows itself counts the work of every card (the "GPU
Engine" counters, which Task Manager also shows), so they are read here through
pdh.dll: no subprocess and no extra package. Each engine's load is the sum over
the programs using it, and the card is as busy as its busiest engine.
"""
from __future__ import annotations

import ctypes
import re
import sys
import threading
import time

_PATH = r"\GPU Engine(*)\Utilization Percentage"
_DOUBLE = 0x00000200
_MORE_DATA = 0x800007D2
_ENGINE = re.compile(r"luid_\w+?_\w+?_phys_\d+_eng_\d+", re.I)

_lock = threading.Lock()
_query = None            # the open query; False once it proved unavailable
_counter = None
_pdh = None


class _Value(ctypes.Structure):
    _fields_ = [("status", ctypes.c_uint32), ("value", ctypes.c_double)]


class _Item(ctypes.Structure):
    _fields_ = [("name", ctypes.c_wchar_p), ("fmt", _Value)]


def _open() -> bool:
    global _query, _counter, _pdh
    _pdh = ctypes.WinDLL("pdh")
    q, c = ctypes.c_void_p(), ctypes.c_void_p()
    if _pdh.PdhOpenQueryW(None, None, ctypes.byref(q)):
        return False
    # The English name works on a Windows in any language.
    if _pdh.PdhAddEnglishCounterW(q, ctypes.c_wchar_p(_PATH), None, ctypes.byref(c)) \
            or _pdh.PdhCollectQueryData(q):
        _pdh.PdhCloseQuery(q)
        return False
    _query, _counter = q, c
    time.sleep(0.3)      # a load is the difference between two samples
    return True


def _read() -> float:
    if _pdh.PdhCollectQueryData(_query):
        return -1.0
    size, count = ctypes.c_uint32(0), ctypes.c_uint32(0)
    get = _pdh.PdhGetFormattedCounterArrayW
    for _ in range(3):   # programs come and go between asking the size and reading
        buf = ctypes.create_string_buffer(size.value) if size.value else None
        r = get(_counter, _DOUBLE, ctypes.byref(size), ctypes.byref(count), buf) & 0xFFFFFFFF
        if r != _MORE_DATA:
            break
    if r or buf is None:
        return -1.0
    engines: dict[str, float] = {}
    for item in (_Item * count.value).from_buffer(buf):
        m = _ENGINE.search(item.name or "")
        if m and item.fmt.status in (0, 1):
            engines[m.group()] = engines.get(m.group(), 0.0) + item.fmt.value
    return max(0.0, min(100.0, max(engines.values()))) if engines else -1.0


def percent() -> float:
    """0 to 100, or -1 when this computer cannot tell."""
    global _query
    if sys.platform != "win32" or _query is False:
        return -1.0
    with _lock:
        try:
            if _query is None and not _open():
                _query = False
                return -1.0
            return _read()
        except Exception:
            return -1.0
