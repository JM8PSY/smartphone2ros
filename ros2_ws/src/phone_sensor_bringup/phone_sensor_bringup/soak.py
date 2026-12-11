#!/usr/bin/env python3
"""長時間の連続稼働試験。1分ごとにレート、途切れ、メモリ、温度を記録し、最後に合否を出す。

    ros2 run phone_sensor_bringup soak -n /phone/pixel7a --device pixel7a --hours 24 --out soak.jsonl
    ros2 run phone_sensor_bringup soak --report soak.jsonl      # 記録から、もう一度まとめだけを出す

Ctrl+Cで止めても、そこまでの結果でまとめる。アプリの設定で「診断」をONにしておくこと。
"""
from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

PERIOD_S = 60.0
MAX_GAP_S = 30.0          # ネットワークの切り替えで許している時間
MAX_LEAK_MB_PER_HOUR = 3  # 24時間で70MBほど
EVENT_DRIVEN = {"wifi/scan", "serial/rx"}  # 何かあったときだけ届くので、黙っていても問題ではない
WARM_UP_S = 1800          # 始めてからしばらくのメモリの増えは、漏れと見なさない
MIN_LEAK_SPAN_S = 3 * 3600  # その後、これだけ測れたら漏れを判定する
LEAK_WINDOW_S = 3600        # 最初と最後のこの長さのうち、いちばん少ないときを比べる


def leak_per_hour(points: list[tuple[float, float]]) -> float | None:
    """(秒, MB)から、1時間あたりの増え方。測った長さが足りなければNone。

    最初と最後の1時間の、いちばん少ないとき（GCの後に残っている分）を比べる。ヒープは1時間ほどの周期で
    増え減りする（実機では、1時間かけて減り、急に戻った）ので、直線を当てはめると、短い試験では漏れと見誤る。
    """
    if len(points) < 2 or points[-1][0] - points[0][0] < MIN_LEAK_SPAN_S:
        return None
    start, end = points[0][0], points[-1][0]
    first = min(v for t, v in points if t <= start + LEAK_WINDOW_S)
    last = min(v for t, v in points if t >= end - LEAK_WINDOW_S)
    return (last - first) * 3600 / (end - start - LEAK_WINDOW_S)


def judge(rows: list[dict]) -> dict:
    """1分ごとの記録をまとめ、問題があれば並べる。"""
    start = rows[0]["time"]
    problems = []
    topics = {}
    for name in rows[0]["topics"]:
        summaries = [r["topics"].get(name, {}) for r in rows]
        rates = [s["rate_hz"] for s in summaries if "rate_hz" in s]
        gaps = [s["max_gap_s"] for s in summaries if "max_gap_s" in s]
        silent = sum(not s.get("count") for s in summaries)
        dropped = [r["dropped"][name] for r in rows if name in r.get("dropped", {})]
        topics[name] = {
            "messages": sum(s.get("count", 0) for s in summaries),
            "min_hz": min(rates, default=0.0), "max_hz": max(rates, default=0.0),
            "max_gap_s": max(gaps, default=float("inf")), "silent_minutes": silent,
            "dropped": dropped[-1] - dropped[0] if dropped else None}
        if name in EVENT_DRIVEN:
            continue
        if silent and topics[name]["messages"]:
            problems.append(f"{name}: {silent}分間、1件も届かなかった")
        if gaps and max(gaps) > MAX_GAP_S:
            problems.append(f"{name}: {max(gaps):.1f}秒途切れた")

    apps = [(r["time"] - start, r["app"]) for r in rows if r.get("app")]
    memory_judged = bool(apps)
    for key in ("java_heap_mb", "native_heap_mb"):
        # 0以下は、読み損ね（始め直した直後に一度出たことがある）
        leak = leak_per_hour([(t, a[key]) for t, a in apps if t >= WARM_UP_S and a[key] > 0])
        memory_judged = memory_judged and leak is not None
        if leak is not None and leak > MAX_LEAK_MB_PER_HOUR:
            problems.append(f"{key}: 1時間に{leak:.1f}MBずつ増えている")
    restarts = sum(b["uptime_s"] < a["uptime_s"] for (_, a), (_, b) in zip(apps, apps[1:]))
    if restarts:
        problems.append(f"アプリが{restarts}回、再起動した")
    thermals = [r["thermal"] for r in rows if r.get("thermal")]
    return {
        "hours": (rows[-1]["time"] - start) / 3600,
        "topics": topics,
        "memory_mb": {k: [apps[0][1][k], apps[-1][1][k]] for k in ("java_heap_mb", "native_heap_mb")} if apps else {},
        "memory_judged": memory_judged,
        "max_battery_c": max((t["battery_c"] for t in thermals), default=None),
        "max_thermal_status": max((t["status"] for t in thermals), default=None),
        "problems": problems,
    }


def print_report(report: dict) -> None:
    print(f"\n{report['hours']:.2f}時間")
    print(f"{'topic':<32}{'messages':>10}{'min_hz':>9}{'max_hz':>9}{'gap_s':>8}{'dropped':>9}")
    for name, t in sorted(report["topics"].items()):
        print(f"{name:<32}{t['messages']:>10}{t['min_hz']:>9.2f}{t['max_hz']:>9.2f}{t['max_gap_s']:>8.2f}{t['dropped'] or 0:>9}")
    for name, (first, last) in report["memory_mb"].items():
        print(f"{name}: {first:.1f} → {last:.1f}MB")
    if not report["memory_mb"]:
        print("アプリのメモリが届かないので、漏れは判定していない（アプリの設定で「診断」をONにする）")
    elif not report.get("memory_judged", True):
        hours = (WARM_UP_S + MIN_LEAK_SPAN_S) / 3600
        print(f"メモリの漏れは判定していない（{hours:g}時間以上測ると判定する）")
    print(f"最高温度: 電池{report['max_battery_c']}度、熱の段階{report['max_thermal_status']}")
    for problem in report["problems"]:
        print("不合格", problem)
    print("不合格" if report["problems"] else "合格")


class DiagnosticsReader:
    """/diagnosticsから、アプリのメモリ、熱、捨てた数を拾う。"""

    def __init__(self, node, device: str, namespace: str):
        from diagnostic_msgs.msg import DiagnosticArray
        self._device = device
        self._prefix = namespace.rstrip("/") + "/"
        self.latest: dict[str, dict[str, str]] = {}
        node.create_subscription(DiagnosticArray, "/diagnostics", self._on_message, 10)

    def _on_message(self, message) -> None:
        for status in message.status:
            if status.hardware_id == self._device:
                self.latest[status.name.removeprefix(f"{self._device}: ")] = {v.key: v.value for v in status.values}

    def take(self) -> dict:
        taken, self.latest = self.latest, {}
        row = {"dropped": {
            name.removeprefix(self._prefix): int(values["dropped"])
            for name, values in taken.items() if name.startswith(self._prefix)}}
        if app := taken.get("app"):
            row["app"] = {k: float(app[k]) for k in ("uptime_s", "java_heap_mb", "native_heap_mb")}
        if (thermal := taken.get("thermal")) and thermal["battery_c"] != "unknown":
            row["thermal"] = {"status": int(thermal["status"]), "battery_c": float(thermal["battery_c"])}
        if clock := taken.get("clock"):
            row["clock"] = clock  # 時刻の基準と、PCの時計との往復。合否には使わない
        return row


def record(namespace: str, device: str, hours: float, out: Path) -> None:
    import rclpy

    from phone_sensor_bringup.recorder import Recorder

    rclpy.init()
    node = rclpy.create_node("phone_soak", start_parameter_services=False)
    recorder = Recorder(node, namespace)
    diagnostics = DiagnosticsReader(node, device, namespace)
    try:
        recorder.subscribe_all(settle=5)
        recorder.take()
        deadline = time.time() + hours * 3600
        with out.open("w", encoding="utf-8") as f:
            while time.time() < deadline:
                recorder.spin(min(PERIOD_S, deadline - time.time()))
                now = time.time()
                row = {"time": now, "topics": {n: log.summary(now) for n, log in recorder.take().items()},
                       **diagnostics.take()}
                f.write(json.dumps(row, ensure_ascii=False) + "\n")
                f.flush()
                rates = ", ".join(f"{n} {s.get('rate_hz', 0):.1f}Hz" for n, s in row["topics"].items())
                print(time.strftime("%H:%M:%S"), rates, row.get("app", {}), flush=True)
    except KeyboardInterrupt:
        pass
    finally:
        node.destroy_node()
        if rclpy.ok():
            rclpy.shutdown()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--report", type=Path, help="記録済みのファイルから、まとめだけを出す")
    parser.add_argument("-n", "--namespace")
    parser.add_argument("--device", help="アプリの端末名（省くと、名前空間の最後の部分）")
    parser.add_argument("--hours", type=float, default=24)
    parser.add_argument("--out", type=Path, default=Path("soak.jsonl"))
    args = parser.parse_args()
    path = args.report or args.out
    if not args.report:
        if not args.namespace:
            parser.error("--namespaceが要る")
        record(args.namespace, args.device or args.namespace.rsplit("/", 1)[-1], args.hours, args.out)
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
    if not rows:
        sys.exit("記録がない（1分未満で止めた）")
    report = judge(rows)
    print_report(report)
    sys.exit(bool(report["problems"]))


if __name__ == "__main__":
    main()
