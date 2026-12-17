"""実機の代わりに、goldenをそのまま流す。VRパネルの見た目を、スマホ無しで確かめるため。

    python tools/vr/replay.py --endpoint tcp/127.0.0.1:7447

流すのは、本物のrmw_zenohノードから取ったキャプチャ（android/core-cdr/src/test/resources/golden）
そのもの。キーもペイロードも本物なので、サーバ側の読み方の検査になる。
値は固定で、変わるのはheaderの時刻だけ（レートと遅れが見えるようにするため）。
"""
from __future__ import annotations

import argparse
import json
import struct
import sys
import time
from pathlib import Path

import zenoh

REPO = Path(__file__).resolve().parents[2]
GOLDEN_DIR = REPO / "android/core-cdr/src/test/resources/golden"

#: goldenの名前 → 流すレート（Hz）。トピックの既定のレート（docs/topics.ja.md）に合わせる
RATES = {
    "imu": 200.0,
    "magnetic_field": 50.0,
    "fluid_pressure": 10.0,
    "illuminance": 5.0,
    "nav_sat_fix": 1.0,
    "twist_with_covariance_stamped": 1.0,
    "battery_state": 1.0,
    "diagnostic_array": 1.0,
}


def with_now(payload: bytes) -> bytes:
    """headerの時刻を今にする。どの型もheaderが先頭にあるので、位置は同じ。"""
    now = time.time()
    out = bytearray(payload)
    struct.pack_into("<iI", out, 4, int(now), int(now % 1 * 1e9))
    return bytes(out)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--endpoint", default="tcp/127.0.0.1:7447", help="つなぐ先（既定 tcp/127.0.0.1:7447）")
    parser.add_argument("--rate-scale", type=float, default=1.0, help="レートをまとめて倍する（軽くしたいとき）")
    args = parser.parse_args()

    config = zenoh.Config()
    config.insert_json5("mode", '"client"')
    config.insert_json5("connect/endpoints", json.dumps([args.endpoint]))
    config.insert_json5("scouting/multicast/enabled", "false")

    topics = []
    with zenoh.open(config) as session:
        for name, rate in RATES.items():
            golden = json.loads((GOLDEN_DIR / f"{name}.json").read_text(encoding="utf-8"))
            topics.append({
                "name": name,
                "publisher": session.declare_publisher(golden["key"]),
                "payload": bytes.fromhex(golden["payload"]),
                "period": 1.0 / (rate * args.rate_scale),
                "next": time.monotonic(),
            })
            print(f"{name:32s} {rate * args.rate_scale:7.1f} Hz")
        print(f"\n{args.endpoint} に流しています。止めるには Ctrl+C")

        sent = 0
        try:
            while True:
                now = time.monotonic()
                soonest = min(t["next"] for t in topics)
                if soonest > now:
                    time.sleep(min(soonest - now, 0.05))
                    continue
                for topic in topics:
                    if topic["next"] <= now:
                        topic["publisher"].put(with_now(topic["payload"]))
                        topic["next"] = max(topic["next"] + topic["period"], now)
                        sent += 1
                if sent % 500 == 0:
                    print(f"\r{sent} 件", end="", flush=True)
        except KeyboardInterrupt:
            print(f"\n止めます（{sent} 件）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
