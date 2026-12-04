#!/usr/bin/env python3
"""インストール済みのROS 2メッセージから型ハッシュを抜き出し、TypeHashes.ktを生成する。

ROS 2 Jazzyの環境で、ビルドしたros2_ws（phone_sensor_msgs）も読み込んでから実行する:
    python tools/typehash/generate.py

型を増やすときは TYPES に足して実行し直す。
"""
from __future__ import annotations

import json
from pathlib import Path

from ament_index_python.packages import get_package_share_directory
from rosidl_pycommon import convert_camel_case_to_lower_case_underscore

OUTPUT = (Path(__file__).resolve().parents[2]
          / "android/core-cdr/src/main/kotlin/phoneros2/cdr/TypeHashes.kt")

# docs/PLAN.md の3章にあるトピックの型
TYPES = [
    "diagnostic_msgs/msg/DiagnosticArray",
    "geometry_msgs/msg/PoseStamped",
    "geometry_msgs/msg/TwistWithCovarianceStamped",
    "nav_msgs/msg/Odometry",
    "phone_sensor_msgs/msg/BleScan",
    "phone_sensor_msgs/msg/GnssRaw",
    "phone_sensor_msgs/msg/WifiScan",
    "sensor_msgs/msg/BatteryState",
    "sensor_msgs/msg/CameraInfo",
    "sensor_msgs/msg/CompressedImage",
    "sensor_msgs/msg/FluidPressure",
    "sensor_msgs/msg/Illuminance",
    "sensor_msgs/msg/Image",
    "sensor_msgs/msg/Imu",
    "sensor_msgs/msg/MagneticField",
    "sensor_msgs/msg/NavSatFix",
    "std_msgs/msg/Bool",
    "std_msgs/msg/Header",
    "std_msgs/msg/Int32",
    "std_msgs/msg/String",
    "std_msgs/msg/UInt8MultiArray",
    "tf2_msgs/msg/TFMessage",
]


def type_hash(ros_type: str) -> str:
    package, kind, name = ros_type.split("/")
    path = Path(get_package_share_directory(package)) / kind / f"{name}.json"
    hashes = json.loads(path.read_text(encoding="utf-8"))["type_hashes"]
    # 入れ子になっている型のハッシュも並んでいるので、自分の型名で選ぶ
    [own] = [h["hash_string"] for h in hashes if h["type_name"] == ros_type]
    return own


def constant_name(ros_type: str) -> str:
    package, _, name = ros_type.split("/")
    return f"{package}_{convert_camel_case_to_lower_case_underscore(name)}".upper()


def render(hashes: dict[str, str]) -> str:
    lines = [
        "// tools/typehash/generate.py が生成したファイル。手で編集しないこと。",
        "package phoneros2.cdr",
        "",
        "/** ROS 2 Jazzyのメッセージの型ハッシュ（REP-2016、RIHS01）。 */",
        "object TypeHashes {",
    ]
    lines += [f'    const val {constant_name(t)} = "{h}"' for t, h in hashes.items()]
    return "\n".join([*lines, "}", ""])


def main() -> None:
    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(render({t: type_hash(t) for t in TYPES}), encoding="utf-8", newline="\n")
    print(f"{OUTPUT}: {len(TYPES)}件")


if __name__ == "__main__":
    main()
