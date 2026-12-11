#!/usr/bin/env python3
"""adbでつないだ端末（またはエミュレータ）のアプリを、PCから動かす。デバッグビルド専用。

    python tools/device/phonectl.py install
    python tools/device/phonectl.py start --usb                        # USBケーブル経由でPCのルータにつなぐ
    python tools/device/phonectl.py start --router tcp/192.168.1.10:7447 --set deviceName=pixel7a
    python tools/device/phonectl.py stop

startは、指定した項目だけを変えて始める。動いていれば、止めてから始める。--resetを付けると、既定の設定から始める。
標準ライブラリだけで動く。端末が複数あるときは --serial で選ぶ。
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
APK = REPO / "android/app/build/outputs/apk/debug/app-debug.apk"
PACKAGE = "phoneros2.app"
PORT = 7447
RESULT_FILE = "files/debug_control_result.txt"  # DebugControlActivityが書く（アプリのデータの中）


def find_adb() -> str:
    if found := shutil.which("adb"):
        return found
    candidates = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT"),
                  Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk", Path.home() / "Android/Sdk"]
    for root in filter(None, candidates):
        for name in ("adb", "adb.exe"):
            if (path := Path(root) / "platform-tools" / name).exists():
                return str(path)
    raise SystemExit("adbが見つからない。ANDROID_HOMEを設定する")


class Device:
    def __init__(self, serial: str | None = None):
        self.path, self.serial = find_adb(), serial
        self._adb = [self.path, *(["-s", serial] if serial else [])]

    def adb(self, *args: str, timeout: float = 120) -> str:
        try:
            result = subprocess.run(
                [*self._adb, *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
        except subprocess.TimeoutExpired:
            raise RuntimeError(f"adb {' '.join(args)}: {timeout:.0f}秒で終わらない") from None
        if result.returncode != 0:
            raise RuntimeError(f"adb {' '.join(args)}: {result.stderr.strip() or result.stdout.strip()}")
        return result.stdout

    def shell(self, *args: str, timeout: float = 120) -> str:
        return self.adb("shell", *args, timeout=timeout)

    def install(self, apk: Path = APK) -> None:
        self.adb("install", "-r", "-g", str(apk))  # -g: 実行時の権限をすべて許可しておく

    def start(self, settings: dict, reset: bool = False) -> None:
        encoded = base64.b64encode(json.dumps(settings).encode()).decode()
        self._launch("--es", "settings", encoded, "--ez", "reset", str(reset).lower(), "--es", "command", "start")

    def stop(self) -> None:
        self._launch("--es", "command", "stop")

    def forward_router(self) -> str:
        """端末の127.0.0.1:7447を、USB経由でPCのルータにつなぐ。"""
        self.adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
        return f"tcp/127.0.0.1:{PORT}"

    def _launch(self, *extras: str) -> None:
        """アプリが受け付けたことまで確かめる（DebugControlActivityが結果をファイルに書く）。"""
        self.shell("input", "keyevent", "KEYCODE_WAKEUP")
        self.shell("run-as", PACKAGE, "rm", "-f", RESULT_FILE)
        out = self.shell("am", "start", "-n", f"{PACKAGE}/.DebugControlActivity", *extras)  # 受け付けたかは、下で待つ
        if "Error" in out:
            raise RuntimeError(out)
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            try:
                result = self.shell("run-as", PACKAGE, "cat", RESULT_FILE, timeout=5).strip()
            except RuntimeError:  # まだ書かれていない
                time.sleep(0.2)
                continue
            if result != "ok":
                raise RuntimeError(f"アプリが受け付けない: {result}")
            return
        raise RuntimeError("アプリが答えない（10秒）")


def parse_value(text: str):
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        return text


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial")
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("install")
    commands.add_parser("stop")
    start = commands.add_parser("start")
    target = start.add_mutually_exclusive_group(required=True)
    target.add_argument("--router")
    target.add_argument("--usb", action="store_true", help="adb reverseでPCのルータにつなぐ")
    start.add_argument("--set", action="append", default=[], metavar="KEY=VALUE", help="設定の上書き（値はJSONでもよい）")
    start.add_argument("--reset", action="store_true", help="今の設定を使わず、既定の設定から始める")
    args = parser.parse_args()

    device = Device(args.serial)
    try:
        if args.command == "install":
            device.install()
        elif args.command == "stop":
            device.stop()
        else:
            settings = {"router": device.forward_router() if args.usb else args.router}
            settings.update((k, parse_value(v)) for k, v in (item.split("=", 1) for item in args.set))
            device.start(settings, args.reset)
    except RuntimeError as e:
        sys.exit(str(e))


if __name__ == "__main__":
    main()
