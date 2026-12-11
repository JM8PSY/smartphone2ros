#!/usr/bin/env python3
"""スマホが出しているトピックの、レート、途切れ、遅延を測る。

    ros2 run phone_sensor_bringup measure --namespace /phone/pixel7a --duration 60
    ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 300 --expect "imu/data=200±5%" --max-gap imu/data=0.5
    ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 60 --adb <端末番号> --json result.json

遅延は「PCに届いた時刻 - header.stamp」。アプリは既定で時刻をPC（ルータ）の時計に合わせるので、そのまま測れる。
アプリの設定で端末の時計を使うようにしたときは、--adb を付けると、adb経由で時計の差を測って補正する
（アプリがPCの時計に合わせているときは、/diagnosticsを見て、補正しない）。
"""
from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import time

import rclpy

from phone_sensor_bringup.recorder import Recorder
from phone_sensor_bringup.soak import DiagnosticsReader
from phone_sensor_bringup.stats import Expectation, TopicLog, clock_difference, phone_ahead_for_delays


def measure_clock(serial: str, adb: str) -> tuple[float, float]:
    samples = []
    for _ in range(20):
        sent = time.time()
        phone = float(subprocess.check_output([adb, "-s", serial, "shell", "date", "+%s.%N"], text=True))
        samples.append((sent, phone, time.time()))
    return clock_difference(samples)


def collect(namespace: str, device: str, duration: float, settle: float) -> tuple[dict[str, TopicLog], float, dict]:
    """(トピック名: 記録, 測り終えた時刻, /diagnosticsのclockの値)を返す。"""
    rclpy.init()
    node = rclpy.create_node("phone_measure", start_parameter_services=False)
    try:
        recorder = Recorder(node, namespace)
        diagnostics = DiagnosticsReader(node, device, namespace)
        recorder.subscribe_all(settle)
        recorder.take()
        recorder.spin(duration)
        return recorder.take(), time.time(), diagnostics.latest.get("clock", {})
    finally:
        node.destroy_node()
        rclpy.shutdown()


def print_table(summaries: dict[str, dict]) -> None:
    print(f"{'topic':<32}{'count':>7}{'Hz':>9}{'gap_s':>8}{'kbps':>9}   delay_ms (median / p95 / max)")
    for topic, s in sorted(summaries.items()):
        if "rate_hz" not in s:
            print(f"{topic:<32}{s['count']:>7}")
            continue
        d = s.get("delay_ms")
        delay = f"{d['median']:.1f} / {d['p95']:.1f} / {d['max']:.1f}" if d else "-"
        backward = f"  時刻の逆戻り{s['backward_stamps']}回" if s.get("backward_stamps") else ""
        print(f"{topic:<32}{s['count']:>7}{s['rate_hz']:>9.2f}{s['max_gap_s']:>8.3f}{s['kbps']:>9.1f}   {delay}{backward}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-n", "--namespace", required=True)
    parser.add_argument("--device", help="アプリの端末名（省くと、名前空間の最後の部分）。/diagnosticsを読むのに使う")
    parser.add_argument("-d", "--duration", type=float, default=30)
    parser.add_argument("--settle", type=float, default=3, help="トピックを探す秒数")
    parser.add_argument("--adb", metavar="SERIAL", help="時計の差を測る端末（adb devicesの番号）")
    parser.add_argument("--adb-path", default=shutil.which("adb") or "adb")
    parser.add_argument("--expect", action="append", default=[], type=Expectation.parse)
    parser.add_argument("--max-gap", action="append", default=[], metavar="TOPIC=SECONDS")
    parser.add_argument("--json")
    args = parser.parse_args()

    device = args.device or args.namespace.rstrip("/").rsplit("/", 1)[-1]
    logs, end, clock = collect(args.namespace, device, args.duration, args.settle)
    # アプリが最後に報告した値と比べるので、測り終えてから測る
    adb_ahead, adb_error = measure_clock(args.adb, args.adb_path) if args.adb else (None, None)
    if adb_ahead is not None:
        print(f"端末の時計はPCより{adb_ahead * 1000:+.1f}ms（誤差±{adb_error * 1000:.1f}ms）")
    error = adb_error
    source = clock.get("source")
    check = None  # アプリとadbで測った、端末の時計のずれの差（秒）
    if source == "router":
        print(f"アプリは時刻をルータ（rmw_zenohdを動かしているPC）の時計に合わせている（往復{clock.get('round_trip_ms')}ms）。"
              "遅延は補正せずに測る")
        app_ahead = clock.get("phone_ahead_ms", "unknown")
        if adb_ahead is not None and app_ahead != "unknown":
            # 同じ「端末の時計のずれ」を2通りに測ったもの。差が、アプリの時刻合わせの誤差（adbの誤差を含む）
            gap = float(app_ahead) - adb_ahead * 1000
            print(f"時刻合わせの確認: アプリが測った端末の時計のずれ{float(app_ahead):+.1f}ms、adbで測ったずれ{adb_ahead * 1000:+.1f}ms、"
                  f"差{gap:+.1f}ms（adbの誤差±{adb_error * 1000:.1f}ms）")
            check = gap / 1000
        if clock.get("round_trip_ms", "unknown") != "unknown":
            error = float(clock["round_trip_ms"]) / 2000  # 時刻合わせの誤差の上限は、往復の半分
    elif source is None:
        print(f"/diagnosticsに「{device}: clock」が届かない。時刻の基準が分からないので、--adbの補正をそのまま使う"
              "（名前空間の最後と端末名が違うなら、--deviceで端末名を渡す）")
    ahead = phone_ahead_for_delays(adb_ahead or 0.0, source)
    summaries = {topic: log.summary(end, ahead) for topic, log in logs.items()}
    print_table(summaries)

    problems = [p for e in args.expect if (p := e.problem(summaries.get(e.topic)))]
    for item in args.max_gap:
        topic, limit = item.split("=")
        gap = summaries.get(topic, {}).get("max_gap_s", float("inf"))
        if gap > float(limit):
            problems.append(f"{topic}: {gap:.3f}秒途切れた（合格は{limit}秒まで）")
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump({
                "duration_s": args.duration, "phone_ahead_s": adb_ahead, "adb_error_s": adb_error, "clock_error_s": error,
                "clock_source": source, "delay_correction_s": ahead, "clock_check_s": check,
                "topics": summaries, "problems": problems}, f, ensure_ascii=False, indent=2)
    for p in problems:
        print("不合格", p)
    if args.expect or args.max_gap:
        print("不合格" if problems else "合格")
    sys.exit(bool(problems))


if __name__ == "__main__":
    main()
