#!/usr/bin/env python3
"""スマホのアプリに読み込ませる設定のQRコードを作る。

    ros2 run phone_sensor_bringup make_qr --set deviceName=pixel7a
    ros2 run phone_sensor_bringup make_qr --router tcp/my-pc.tailnet.ts.net:7447 --set imu.rateHz=100 --out qr.png
    ros2 run phone_sensor_bringup make_qr --calibration ost.yaml --no-router   # カメラの校正値だけを送る

--routerを省くと、このPCのLANのアドレスを使う。アプリは、QRコードに書いてある項目だけを上書きする。
"""
from __future__ import annotations

import argparse
import copy
import json
import socket
import sys
from pathlib import Path

import yaml


def local_address() -> str:
    """外に出るときに使うアドレス。UDPなので、実際には何も送らない。"""
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        try:
            s.connect(("192.0.2.1", 9))
        except OSError as e:  # 外につながっていないLANなど
            raise SystemExit("このPCのアドレスを決められない。--router tcp/<アドレス>:7447 を付ける") from e
        return s.getsockname()[0]


def parse_value(text: str):
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        return text


def calibration_from_yaml(text: str) -> dict:
    """camera_calibrationが書き出すost.yamlを、アプリの設定の形に直す。"""
    data = yaml.safe_load(text)
    try:
        return {
            "width": data["image_width"],
            "height": data["image_height"],
            "distortionModel": data["distortion_model"],
            "d": [float(v) for v in data["distortion_coefficients"]["data"]],
            "k": [float(v) for v in data["camera_matrix"]["data"]],
        }
    except (KeyError, TypeError) as e:
        raise SystemExit(f"camera_calibrationの結果ではない（image_widthやcamera_matrixが要る）: {e}") from e


def build_settings(
        router: str | None, base: dict | None = None, overrides: list[str] = (), calibration: dict | None = None) -> dict:
    settings = copy.deepcopy(base or {})
    if router:
        settings["router"] = router
    for item in overrides:
        path, value = item.split("=", 1)
        *groups, key = path.split(".")
        target = settings
        for group in groups:
            target = target.setdefault(group, {})
        target[key] = parse_value(value)
    if calibration:
        settings.setdefault("camera", {})["calibration"] = calibration
    return settings


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    target = parser.add_mutually_exclusive_group()
    target.add_argument("--router", help="例: tcp/192.168.1.10:7447")
    target.add_argument("--no-router", action="store_true", help="ルータの設定は変えない")
    parser.add_argument("--file", type=Path, help="もとにする設定のJSON")
    parser.add_argument("--set", action="append", default=[], metavar="KEY=VALUE", help="例: imu.rateHz=100")
    parser.add_argument("--calibration", type=Path, help="camera_calibrationの結果（ost.yaml）")
    parser.add_argument("--out", type=Path, help="画像として保存する（PNG）。省くと端末に表示する")
    args = parser.parse_args()

    router = None if args.no_router else args.router or f"tcp/{local_address()}:7447"
    settings = build_settings(
        router,
        base=json.loads(args.file.read_text(encoding="utf-8")) if args.file else None,
        overrides=args.set,
        calibration=calibration_from_yaml(args.calibration.read_text(encoding="utf-8")) if args.calibration else None)
    text = json.dumps(settings, separators=(",", ":"), ensure_ascii=False)
    print(json.dumps(settings, indent=2, ensure_ascii=False))

    import qrcode
    code = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_L, border=2)
    code.add_data(text)
    if args.out:
        code.make_image().save(args.out)
        print(f"保存: {args.out}")
    else:
        sys.stdout.reconfigure(encoding="utf-8")
        code.print_ascii(invert=True)


if __name__ == "__main__":
    main()
