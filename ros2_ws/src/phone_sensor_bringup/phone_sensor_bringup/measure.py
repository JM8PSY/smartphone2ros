#!/usr/bin/env python3
"""スマホが出しているトピックの、レート、途切れ、遅延を測る。

    ros2 run phone_sensor_bringup measure --namespace /phone/pixel7a --duration 60
    ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 300 --expect "imu/data=200±5%" --max-gap imu/data=0.5
    ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 60 --adb <端末番号> --json result.json

遅延は「PCに届いた時刻 - header.stamp」。PCと端末の時計がずれていると、その分だけ狂う。
--adb を付けると、adb経由で時計の差を測って補正する。
"""
from __future__ import annotations

import argparse
import json
import shutil
import struct
import subprocess
import sys
import time

import rclpy
from rclpy.qos import qos_profile_sensor_data, QoSProfile
from rosidl_runtime_py.utilities import get_message

from phone_sensor_bringup.stats import Expectation, TopicLog, clock_difference


def stamp_of(payload: bytes) -> float:
    """先頭がstd_msgs/Headerの型の、CDRの先頭にある時刻。全体を読むより速い。"""
    sec, nanosec = struct.unpack_from("<iI", payload, 4)
    return sec + nanosec * 1e-9


def starts_with_header(message_type) -> bool:
    return next(iter(message_type.get_fields_and_field_types().values()), None) == "std_msgs/Header"


def measure_clock(serial: str, adb: str) -> tuple[float, float]:
    samples = []
    for _ in range(20):
        sent = time.time()
        phone = float(subprocess.check_output([adb, "-s", serial, "shell", "date", "+%s.%N"], text=True))
        samples.append((sent, phone, time.time()))
    return clock_difference(samples)


def collect(namespace: str, duration: float, settle: float) -> tuple[dict[str, TopicLog], float]:
    """名前空間の下の全トピックを購読し、(トピック名: 記録, 測り終えた時刻)を返す。"""
    rclpy.init()
    node = rclpy.create_node("phone_measure", start_parameter_services=False)
    logs: dict[str, TopicLog] = {}
    recording = False
    prefix = namespace.rstrip("/") + "/"

    def subscribe(topic: str, type_name: str) -> None:
        message_type = get_message(type_name)
        has_stamp = starts_with_header(message_type)
        log = logs[topic.removeprefix(prefix)] = TopicLog()

        def on_message(payload: bytes) -> None:
            if recording:
                log.add(time.time(), stamp_of(payload) if has_stamp else None, len(payload))

        reliable = all(p.qos_profile.reliability.name == "RELIABLE" for p in node.get_publishers_info_by_topic(topic))
        qos = QoSProfile(depth=100) if reliable else qos_profile_sensor_data
        node.create_subscription(message_type, topic, on_message, qos, raw=True)

    def spin(seconds: float) -> None:
        deadline = time.monotonic() + seconds
        while (left := deadline - time.monotonic()) > 0:
            rclpy.spin_once(node, timeout_sec=left)

    try:
        spin(settle)
        for topic, types in node.get_topic_names_and_types():
            if topic.startswith(prefix) and node.count_publishers(topic):
                subscribe(topic, types[0])
        spin(1.0)
        recording = True
        spin(duration)
        return logs, time.time()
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
    parser.add_argument("-d", "--duration", type=float, default=30)
    parser.add_argument("--settle", type=float, default=3, help="トピックを探す秒数")
    parser.add_argument("--adb", metavar="SERIAL", help="時計の差を測る端末（adb devicesの番号）")
    parser.add_argument("--adb-path", default=shutil.which("adb") or "adb")
    parser.add_argument("--expect", action="append", default=[], type=Expectation.parse)
    parser.add_argument("--max-gap", action="append", default=[], metavar="TOPIC=SECONDS")
    parser.add_argument("--json")
    args = parser.parse_args()

    ahead, error = measure_clock(args.adb, args.adb_path) if args.adb else (0.0, None)
    if error is not None:
        print(f"端末の時計はPCより{ahead * 1000:+.1f}ms（誤差±{error * 1000:.1f}ms）")
    logs, end = collect(args.namespace, args.duration, args.settle)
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
                "duration_s": args.duration, "phone_ahead_s": ahead, "clock_error_s": error,
                "topics": summaries, "problems": problems}, f, ensure_ascii=False, indent=2)
    for p in problems:
        print("不合格", p)
    if args.expect or args.max_gap:
        print("不合格" if problems else "合格")
    sys.exit(bool(problems))


if __name__ == "__main__":
    main()
