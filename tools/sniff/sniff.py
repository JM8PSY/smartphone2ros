#!/usr/bin/env python3
"""Zenohルータに接続し、流れるデータとliveliness tokenをすべてダンプする。

使い方:
    python tools/sniff/sniff.py [-e tcp/localhost:7447] [--out capture.jsonl] [--duration 10]
"""
from __future__ import annotations

import argparse
import json
import time
from collections.abc import Callable

import zenoh

from wire import parse_attachment, parse_liveliness

DEFAULT_ENDPOINT = "tcp/localhost:7447"
# `@`で始まる要素は`**`に一致しないため、AdvancedPublisherのtokenは別に購読する
LIVELINESS_KEYS = ("@ros2_lv/**", "**/@adv/**")


def open_session(endpoint: str) -> zenoh.Session:
    config = zenoh.Config()
    config.insert_json5("mode", '"client"')
    config.insert_json5("connect/endpoints", json.dumps([endpoint]))
    config.insert_json5("scouting/multicast/enabled", "false")
    return zenoh.open(config)


def to_record(source: str, sample: zenoh.Sample) -> dict:
    return {
        "source": source,
        "kind": str(sample.kind).removeprefix("SampleKind."),
        "key": str(sample.key_expr),
        "payload": sample.payload.to_bytes().hex(),
        "attachment": sample.attachment.to_bytes().hex() if sample.attachment else None,
        "encoding": str(sample.encoding),
        "congestion_control": str(sample.congestion_control).removeprefix("CongestionControl."),
        "priority": str(sample.priority).removeprefix("Priority."),
        "express": sample.express,
        "timestamp": str(sample.timestamp) if sample.timestamp else None,
    }


def subscribe(session: zenoh.Session, on_record: Callable[[dict], None]) -> None:
    """購読はセッションを閉じるまで続く。"""
    for key in LIVELINESS_KEYS:
        session.liveliness().declare_subscriber(
            key, lambda s: on_record(to_record("liveliness", s)), history=True)
    session.declare_subscriber("**", lambda s: on_record(to_record("data", s)))


def describe(record: dict) -> str:
    lines = [f"[{record['source']}] {record['kind']} {record['key']}"]
    if record["source"] == "liveliness":
        try:
            lines.append(f"    {parse_liveliness(record['key'])}")
        except ValueError:
            pass  # @advのtokenなど。キーだけ表示する
        return "\n".join(lines)
    if record["attachment"]:
        raw = bytes.fromhex(record["attachment"])
        try:
            a = parse_attachment(raw)
            lines.append(f"    seq={a.sequence_number} stamp={a.source_timestamp_ns} gid={a.gid.hex()}")
        except ValueError as e:
            lines.append(f"    {e}")
    payload = record["payload"]
    lines.append(f"    payload {len(payload) // 2}B: {payload[:160]}{'…' if len(payload) > 160 else ''}")
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-e", "--endpoint", default=DEFAULT_ENDPOINT)
    parser.add_argument("--out", help="1行1サンプルのJSON Linesで保存する")
    parser.add_argument("--duration", type=float, help="秒。省略するとCtrl+Cまで続ける")
    args = parser.parse_args()

    out = open(args.out, "w", encoding="utf-8") if args.out else None

    def on_record(record: dict) -> None:
        print(describe(record), flush=True)
        if out:
            out.write(json.dumps(record, ensure_ascii=False) + "\n")
            out.flush()

    with open_session(args.endpoint) as session:
        subscribe(session, on_record)
        deadline = time.monotonic() + args.duration if args.duration else float("inf")
        try:
            while time.monotonic() < deadline:
                time.sleep(0.2)
        except KeyboardInterrupt:
            pass
    if out:
        out.close()


if __name__ == "__main__":
    main()
