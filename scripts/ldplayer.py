"""Start LDPlayer for a test without showing it on the screen, or stop it: python scripts/ldplayer.py start|stop

Its launcher has no option for that, so its window is minimized the moment it appears (user 2026-12-21). What the
emulator shows is seen through adb (screencap). An LDPlayer that runs already is left as it is.
"""
import argparse
import ctypes
import os
import pathlib
import subprocess
import sys
import time

from adb_target import verified_adb

CONSOLE = pathlib.Path(os.environ.get("LDPLAYER_HOME", "E:/leidian/LDPlayer14"))/"ldconsole.exe"
SERIAL = "127.0.0.2:5555"
SW_MINIMIZE, SW_SHOWMINNOACTIVE = 6, 7


def console(*args):
    return subprocess.run([str(CONSOLE), *args], check=True, capture_output=True, timeout=60).stdout.decode("mbcs").strip()


def state():
    """Of this one emulator: (its main window, 0 without one; whether Android has started; its process, -1 without one)."""
    line = next(line for line in console("list2").splitlines() if line.startswith("0,"))
    _, window, _, started, process, *_ = line.rsplit(",", 8)
    return int(window), started == "1", int(process)


def keep_minimized(window, seconds=0):
    """Minimizes the window if it is on the screen, waiting that long for it to appear."""
    user32 = ctypes.windll.user32
    end = time.monotonic()+seconds
    while not user32.IsWindowVisible(window):
        if time.monotonic() >= end:
            return
        time.sleep(0.002)
    if not user32.IsIconic(window):
        # In front it would keep the keyboard although minimized; this way the window before it gets it back.
        user32.ShowWindowAsync(window, SW_MINIMIZE if user32.GetForegroundWindow() == window else SW_SHOWMINNOACTIVE)


def booted():
    try:
        return state()[1] and subprocess.check_output(verified_adb(SERIAL)+["shell", "getprop", "sys.boot_completed"], timeout=15).strip() == b"1"
    except (ValueError, subprocess.SubprocessError):
        return False


def start(seconds=120):
    if state()[2] != -1:
        print("LDPlayer runs already; its window is left as it is")
        return
    console("launch", "--index", "0")
    end = time.monotonic()+seconds
    while not (window := state()[0]):
        if time.monotonic() > end:
            sys.exit("LDPlayer did not open")
    keep_minimized(window, 30)
    while not booted():
        if time.monotonic() > end:
            sys.exit("Android did not start in LDPlayer")
        time.sleep(1)
        keep_minimized(window)
    print("LDPlayer is ready, minimized:", bool(ctypes.windll.user32.IsIconic(window)))


def stop(seconds=60):
    if state()[2] != -1:
        console("quit", "--index", "0")
    end = time.monotonic()+seconds
    while state()[2] != -1:
        if time.monotonic() > end:
            sys.exit("LDPlayer did not stop")
        time.sleep(1)
    print("LDPlayer is stopped")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=("start", "stop"))
    {"start": start, "stop": stop}[parser.parse_args().command]()
