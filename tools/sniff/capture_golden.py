#!/usr/bin/env python3
"""本物のrmw_zenohノードを動かしてキャプチャし、goldenファイルを作り直す。

ルータ（localhost限定）、demo_nodes_cppのtalkerとlistener、golden_node.pyを起動する。
ROS 2 Jazzyの環境で、ビルドしたros2_ws（phone_sensor_msgs）も読み込んでから実行する:
    python tools/sniff/capture_golden.py              # すべて作り直す
    python tools/sniff/capture_golden.py battery mag  # 指定したものだけ

パディングを調べるときにわざと壊したデータを読ませるので、
"sequence size exceeds remaining buffer" が何行か出るのは正常。
"""
from __future__ import annotations

import json
import os
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path

from ament_index_python.packages import get_package_prefix
from rclpy.serialization import deserialize_message
from rosidl_runtime_py.convert import message_to_ordereddict
from rosidl_runtime_py.utilities import get_message

import sniff
from padding import padding_offsets, zero_padding
from wire import gid_from_liveliness, parse_attachment, parse_data_key, parse_liveliness

HERE = Path(__file__).resolve().parent
OUT_DIR = HERE.parents[1] / "android/core-cdr/src/test/resources/golden"
PORT = 7447
# talkerは毎回内容が変わるので、比べるのは固定値を出すgolden_nodeの分だけ
SAMPLES_TO_COMPARE = 5
CASES = {
    "talker_string": "/chatter",
    "string": "/phone/pixel7a/chatter",
    "header": "/phone/pixel7a/golden/header",
    "imu": "/phone/pixel7a/imu/data",
    "nav_sat_fix": "/phone/pixel7a/gnss/fix",
    "compressed_image": "/phone/pixel7a/camera/image_raw/compressed",
    "tf_static": "/tf_static",
    "magnetic_field": "/phone/pixel7a/mag",
    "fluid_pressure": "/phone/pixel7a/pressure",
    "illuminance": "/phone/pixel7a/illuminance",
    "twist_with_covariance_stamped": "/phone/pixel7a/gnss/vel",
    "camera_info": "/phone/pixel7a/camera/camera_info",
    "battery_state": "/phone/pixel7a/battery",
    "diagnostic_array": "/diagnostics",
    "bool": "/phone/pixel7a/cmd/torch",
    "int32": "/phone/pixel7a/cmd/vibrate",
    "u_int8_multi_array": "/phone/pixel7a/serial/rx",
    "pose_stamped": "/phone/pixel7a/arcore/pose",
    "odometry": "/phone/pixel7a/arcore/odom",
    "image": "/phone/pixel7a/arcore/depth",
    "ble_scan": "/phone/pixel7a/ble/scan",
    "wifi_scan": "/phone/pixel7a/wifi/scan",
    "gnss_raw": "/phone/pixel7a/gnss/raw",
}
SUBSCRIPTION = "listener_subscription"
ENV = {**os.environ, "RMW_IMPLEMENTATION": "rmw_zenoh_cpp", "ROS_DOMAIN_ID": "0"}
# LANに公開しない。Windowsでは`[::]`がIPv4を受けないので、IPv4とIPv6を両方書く
ROUTER_ENV = {
    **ENV,
    "ZENOH_CONFIG_OVERRIDE": f'listen/endpoints=["tcp/127.0.0.1:{PORT}","tcp/[::1]:{PORT}"]',
}


def executable(package: str, name: str) -> str:
    suffix = ".exe" if os.name == "nt" else ""
    return str(Path(get_package_prefix(package)) / "lib" / package / (name + suffix))


def port_is_open() -> bool:
    with socket.socket() as s:
        s.settimeout(0.5)
        return s.connect_ex(("127.0.0.1", PORT)) == 0


def wait_until(condition, timeout: float, what: str, detail=lambda: "") -> None:
    deadline = time.monotonic() + timeout
    while not condition():
        if time.monotonic() > deadline:
            raise SystemExit(f"時間切れ: {what} {detail()}")
        time.sleep(0.1)


def ros_type_of(dds_type: str) -> str:
    package, _, _, name = dds_type.split("::")
    return f"{package}/msg/{name.removesuffix('_')}"


def build_golden(records: list[dict], topic: str) -> dict:
    data = [r for r in records if r["source"] == "data" and parse_data_key(r["key"]).topic == topic]
    first = data[0]
    tokens = {r["key"] for r in records if r["source"] == "liveliness" and r["key"].startswith("@ros2_lv/")}
    gid = parse_attachment(bytes.fromhex(first["attachment"])).gid
    [publisher] = [k for k in tokens if gid_from_liveliness(k) == gid]
    pub = parse_liveliness(publisher)
    [node] = [k for k in tokens if k.startswith("/".join(publisher.split("/")[:4]) + "/")
              and parse_liveliness(k).kind == "NN" and parse_liveliness(k).node_name == pub.node_name]
    ros_type = ros_type_of(pub.type_name)
    message_type = get_message(ros_type)
    padding = padding_offsets(bytes.fromhex(first["payload"]), message_type)
    payload = zero_padding(bytes.fromhex(first["payload"]), padding)
    if topic != "/chatter":
        for r in data[:SAMPLES_TO_COMPARE]:
            if zero_padding(bytes.fromhex(r["payload"]), padding) != payload:
                raise SystemExit(f"{topic}: 同じメッセージなのに、パディング以外のバイトが違う")
    message = deserialize_message(payload, message_type)
    return {
        "ros_type": ros_type,
        "key": first["key"],
        "node_liveliness": node,
        "liveliness": publisher,
        "adv_liveliness": sorted(
            r["key"] for r in records
            if r["source"] == "liveliness" and r["key"].startswith(first["key"] + "/@adv/")),
        "attachment": first["attachment"],
        "encoding": first["encoding"],
        "congestion_control": first["congestion_control"],
        "priority": first["priority"],
        "express": first["express"],
        "payload": payload.hex(),
        "padding": padding,
        "message": message_to_ordereddict(message),
    }


def main() -> None:
    wanted = sys.argv[1:] or [*CASES, SUBSCRIPTION]
    if unknown := set(wanted) - {*CASES, SUBSCRIPTION}:
        raise SystemExit(f"知らない名前: {unknown}。使えるのは {[*CASES, SUBSCRIPTION]}")
    if port_is_open():
        raise SystemExit(f"ポート{PORT}はすでに使われている。ほかのルータを止めてから実行する")
    records: list[dict] = []
    lock = threading.Lock()

    def on_record(record: dict) -> None:
        with lock:
            records.append(record)

    def snapshot() -> list[dict]:
        with lock:
            return list(records)

    def counts() -> dict[str, int]:
        result = dict.fromkeys(CASES.values(), 0)
        for r in snapshot():
            if r["source"] == "data" and (t := parse_data_key(r["key"]).topic) in result:
                result[t] += 1
        return result

    processes: list[subprocess.Popen] = []

    def start(*command: str, env: dict = ENV, stderr=None) -> None:
        processes.append(subprocess.Popen(command, env=env, stdout=subprocess.DEVNULL, stderr=stderr))

    try:
        start(executable("rmw_zenoh_cpp", "rmw_zenohd"), env=ROUTER_ENV)
        wait_until(port_is_open, 15, "ルータの起動")
        with sniff.open_session(f"tcp/127.0.0.1:{PORT}") as session:
            sniff.subscribe(session, on_record)
            time.sleep(1.0)
            start(executable("demo_nodes_cpp", "listener"), stderr=subprocess.DEVNULL)
            start(executable("demo_nodes_cpp", "talker"), stderr=subprocess.DEVNULL)
            start(sys.executable, str(HERE / "golden_node.py"))
            wait_until(lambda: min(counts().values()) >= SAMPLES_TO_COMPARE, 30, "全トピックのキャプチャ", counts)
            captured = snapshot()
    finally:
        for p in reversed(processes):
            p.terminate()
            p.wait(10)

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for name in wanted:
        if name == SUBSCRIPTION:
            continue
        golden = build_golden(captured, CASES[name])
        path = OUT_DIR / f"{name}.json"
        path.write_text(json.dumps(golden, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
        print(f"{path.name}: {len(golden['payload']) // 2}B")
    if SUBSCRIPTION not in wanted:
        return
    subscriptions = sorted({
        r["key"] for r in captured
        if r["source"] == "liveliness" and "/MS/" in r["key"] and "/%chatter/" in r["key"]})
    (OUT_DIR / f"{SUBSCRIPTION}.txt").write_text(
        "\n".join(subscriptions) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
