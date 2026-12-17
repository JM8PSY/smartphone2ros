"""cdr.pyを、Kotlin側と同じgoldenで確かめる。

goldenは本物のrmw_zenohノードから取ったもの（docs/protocol-notes.md）。
payloadはそのときのバイト列、messageはそのときの値。記憶で書いた期待値ではない。
"""
from __future__ import annotations

import json
import math
from pathlib import Path

import pytest

from cdr import CdrError, CdrReader, DECODERS, decode, quaternion_to_rpy

GOLDEN_DIR = Path(__file__).resolve().parents[3] / "android/core-cdr/src/test/resources/golden"

#: goldenのファイル名 → ROSの型名。VRパネルが読む型だけ。
GOLDEN = {
    "imu": "sensor_msgs/msg/Imu",
    "magnetic_field": "sensor_msgs/msg/MagneticField",
    "fluid_pressure": "sensor_msgs/msg/FluidPressure",
    "illuminance": "sensor_msgs/msg/Illuminance",
    "nav_sat_fix": "sensor_msgs/msg/NavSatFix",
    "battery_state": "sensor_msgs/msg/BatteryState",
    "twist_with_covariance_stamped": "geometry_msgs/msg/TwistWithCovarianceStamped",
    "diagnostic_array": "diagnostic_msgs/msg/DiagnosticArray",
}


def load(name: str) -> dict:
    golden = json.loads((GOLDEN_DIR / f"{name}.json").read_text(encoding="utf-8"))
    if name == "diagnostic_array":
        # rclpyはROSのbyte型を1文字の文字列にする。Kotlin側のGoldenTestと同じく、数に直してから比べる
        for status in golden["message"]["status"]:
            status["level"] = ord(status["level"])
    return golden


def same(actual, expected, path: str = "") -> None:
    """NaNどうしを等しいとみなして比べる。float32はPythonのfloatに広がるので、少しの誤差を許す。"""
    if isinstance(expected, dict):
        assert isinstance(actual, dict), f"{path}: dictでない"
        assert set(actual) == set(expected), f"{path}: 項目が違う {sorted(set(actual) ^ set(expected))}"
        for key in expected:
            same(actual[key], expected[key], f"{path}.{key}")
    elif isinstance(expected, list):
        assert isinstance(actual, list), f"{path}: listでない"
        assert len(actual) == len(expected), f"{path}: 要素数が違う {len(actual)} != {len(expected)}"
        for i, (a, e) in enumerate(zip(actual, expected)):
            same(a, e, f"{path}[{i}]")
    elif isinstance(expected, float):
        if math.isnan(expected):
            assert math.isnan(actual), f"{path}: NaNのはずが {actual}"
        else:
            assert actual == pytest.approx(expected, rel=1e-6, abs=1e-9), f"{path}: {actual} != {expected}"
    else:
        assert actual == expected, f"{path}: {actual} != {expected}"


@pytest.mark.parametrize("name", sorted(GOLDEN))
def test_goldenと同じ値になる(name: str) -> None:
    golden = load(name)
    assert golden["ros_type"] == GOLDEN[name], "goldenの型名が変わっている"
    actual = decode(golden["ros_type"], bytes.fromhex(golden["payload"]))
    same(actual, golden["message"])


@pytest.mark.parametrize("name", sorted(GOLDEN))
def test_goldenを全部読み切る(name: str) -> None:
    """パディング以外に読み残しがないこと。余れば、どこかの項目を読み落としている。"""
    golden = load(name)
    payload = bytes.fromhex(golden["payload"])
    reader = CdrReader(payload)
    DECODERS[golden["ros_type"]](reader)
    left = len(payload) - 4 - reader._pos
    assert left < 8, f"{left}バイト読み残している"


def test_読まない型はNoneになる() -> None:
    assert decode("sensor_msgs/msg/CompressedImage", bytes.fromhex(load("compressed_image")["payload"])) is None


def test_CDR_LEでなければ例外() -> None:
    with pytest.raises(CdrError):
        CdrReader(b"\x00\x00\x00\x00" + b"\x01" * 16)


def test_短すぎれば例外() -> None:
    with pytest.raises(CdrError):
        CdrReader(b"\x00\x01")


def test_途中で切れていれば例外() -> None:
    """ネットワークから来たものとして、落ちずに例外になること。"""
    payload = bytes.fromhex(load("imu")["payload"])
    with pytest.raises(CdrError):
        decode("sensor_msgs/msg/Imu", payload[:32])


def test_長さが嘘でも例外で止まる() -> None:
    # 文字列の長さに巨大な値を入れる（ヘッダ4 + stamp 8 のあとがframe_idの長さ）
    payload = bytearray(bytes.fromhex(load("imu")["payload"]))
    payload[12:16] = (0xFFFFFF).to_bytes(4, "little")
    with pytest.raises(CdrError):
        decode("sensor_msgs/msg/Imu", bytes(payload))


def test_水平で静止した姿勢のrpyは0() -> None:
    roll, pitch, yaw = quaternion_to_rpy({"x": 0.0, "y": 0.0, "z": 0.0, "w": 1.0})
    assert (roll, pitch, yaw) == (0.0, 0.0, 0.0)


def test_z軸まわり90度のyaw() -> None:
    half = math.sqrt(0.5)
    _, _, yaw = quaternion_to_rpy({"x": 0.0, "y": 0.0, "z": half, "w": half})
    assert yaw == pytest.approx(math.pi / 2)


def test_真上を向いてもasinが壊れない() -> None:
    """丸め誤差でsinが1をわずかに超えても、例外にならないこと。"""
    half = math.sqrt(0.5)
    _, pitch, _ = quaternion_to_rpy({"x": 0.0, "y": half, "z": 0.0, "w": half})
    assert pitch == pytest.approx(math.pi / 2)
    _, down, _ = quaternion_to_rpy({"x": 0.0, "y": -half, "z": 0.0, "w": half})
    assert down == pytest.approx(-math.pi / 2)
