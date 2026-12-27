"""
gui/frameless.py - the window without Windows' grey title bar, still a window.

The native styles stay on (so snapping, shaking, resizing from the edges and the
minimise animation all work) and only the painted frame is taken away, by
answering WM_NCCALCSIZE. The app's own header plays the title bar: dragging it
moves the window and a double click maximises it.
"""
from __future__ import annotations

import sys

from PyQt6.QtCore import QPoint, QRect, Qt
from PyQt6.QtWidgets import QAbstractButton, QApplication

_WIN = sys.platform == "win32"
_EDGE = 6                    # logical pixels that resize

if _WIN:
    import ctypes
    from ctypes import wintypes

    _u = ctypes.WinDLL("user32", use_last_error=True)
    _u.GetWindowLongPtrW.restype = ctypes.c_ssize_t
    _u.GetWindowLongPtrW.argtypes = [wintypes.HWND, ctypes.c_int]
    _u.SetWindowLongPtrW.restype = ctypes.c_ssize_t
    _u.SetWindowLongPtrW.argtypes = [wintypes.HWND, ctypes.c_int, ctypes.c_ssize_t]
    _u.SetWindowPos.argtypes = [wintypes.HWND, wintypes.HWND] + [ctypes.c_int] * 4 + [wintypes.UINT]
    _u.IsZoomed.argtypes = [wintypes.HWND]
    _u.GetWindowRect.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.RECT)]
    _u.MonitorFromWindow.restype = wintypes.HMONITOR
    _u.MonitorFromWindow.argtypes = [wintypes.HWND, wintypes.DWORD]

    class _MonitorInfo(ctypes.Structure):
        _fields_ = [("cbSize", wintypes.DWORD), ("rcMonitor", wintypes.RECT),
                    ("rcWork", wintypes.RECT), ("dwFlags", wintypes.DWORD)]

    _u.GetMonitorInfoW.argtypes = [wintypes.HMONITOR, ctypes.POINTER(_MonitorInfo)]


def prepare(window) -> None:
    """Before the window is shown."""
    if _WIN:
        window.setWindowFlag(Qt.WindowType.FramelessWindowHint, True)


def apply(window) -> None:
    """Once, when the native window exists: give back what makes it a window."""
    if not _WIN:
        return
    hwnd = int(window.winId())
    style = _u.GetWindowLongPtrW(hwnd, -16)
    # caption | thick frame | system menu | minimise | maximise
    _u.SetWindowLongPtrW(hwnd, -16, style | 0x00C00000 | 0x00040000 | 0x00080000 | 0x00020000 | 0x00010000)
    # frame changed, no move, no size, no z-order, no activate
    _u.SetWindowPos(hwnd, None, 0, 0, 0, 0, 0x0020 | 0x0002 | 0x0001 | 0x0004 | 0x0010)


def native_event(window, header, message):
    """The answer to a Windows message, or None to let Qt handle it."""
    if not _WIN:
        return None
    msg = wintypes.MSG.from_address(int(message))
    if msg.message == 0x0083 and msg.wParam:              # WM_NCCALCSIZE
        if _u.IsZoomed(msg.hWnd) and not window.isFullScreen():
            info = _MonitorInfo(cbSize=ctypes.sizeof(_MonitorInfo))
            if _u.GetMonitorInfoW(_u.MonitorFromWindow(msg.hWnd, 2), ctypes.byref(info)):
                # A maximised window hangs over the screen by its frame.
                ctypes.cast(msg.lParam, ctypes.POINTER(wintypes.RECT))[0] = info.rcWork
        return 0
    if msg.message == 0x0084:                             # WM_NCHITTEST
        rect = wintypes.RECT()
        _u.GetWindowRect(msg.hWnd, ctypes.byref(rect))
        x = ctypes.c_short(msg.lParam & 0xFFFF).value - rect.left
        y = ctypes.c_short((msg.lParam >> 16) & 0xFFFF).value - rect.top
        return _hit(window, header, x, y, rect.right - rect.left, rect.bottom - rect.top)
    return None


def _hit(window, header, x: int, y: int, w: int, h: int):
    if window.isFullScreen():
        return None
    ratio = window.devicePixelRatioF() or 1.0
    if not window.isMaximized():
        edge = _EDGE * ratio
        left, right, top, bottom = x < edge, x >= w - edge, y < edge, y >= h - edge
        for hit, code in ((top and left, 13), (top and right, 14), (bottom and left, 16),
                          (bottom and right, 17), (left, 10), (right, 11), (top, 12), (bottom, 15)):
            if hit:
                return code
    child = window.childAt(QPoint(int(x / ratio), int(y / ratio)))
    if child is not None and (child is header or header.isAncestorOf(child)) \
            and not isinstance(child, QAbstractButton):
        return 2                                          # the title bar
    return None


# ── where it was ──────────────────────────────────────────────────────────────

def place_of(window) -> dict | None:
    if window.isMinimized() or window.isFullScreen():
        return None
    maximised = window.isMaximized()
    r = window.normalGeometry() if maximised else window.geometry()
    if r.width() < 100 or r.height() < 100:
        return None
    return {"x": r.x(), "y": r.y(), "w": r.width(), "h": r.height(), "max": maximised}


def restore(window, place: dict) -> bool:
    """Put the window back. False when that spot is on no screen any more."""
    try:
        r = QRect(int(place["x"]), int(place["y"]), int(place["w"]), int(place["h"]))
    except (KeyError, TypeError, ValueError):
        return False
    grip = QRect(r.x(), r.y(), r.width(), 40)             # enough of the header to grab
    if not any((s := scr.availableGeometry().intersected(grip)).width() >= 120 and s.height() >= 20
               for scr in QApplication.screens()):
        return False
    window.setGeometry(r)
    if place.get("max"):
        window.setWindowState(window.windowState() | Qt.WindowState.WindowMaximized)
    return True
