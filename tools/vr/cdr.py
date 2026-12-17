"""rmw_zenohが流すCDR（CDR_LE）を読む。

KotlinのCdrWriter/CdrReader（android/core-cdr）の逆。数えるアラインメントのそろえ方も同じで、
カプセル化ヘッダ（4バイト）の直後を位置0とする。

ここにあるのは、VRの数値パネルに出す型だけ。画像や点群は読まない。
正しさは、Kotlin側と同じgolden（android/core-cdr/src/test/resources/golden）で確かめる。
"""
from __future__ import annotations

import math
import struct
from typing import Any, Callable

HEADER_SIZE = 4
CDR_LE = b"\x00\x01"


class CdrError(ValueError):
    """CDRとして読めなかった。"""


class CdrReader:
    """届いたバイト列を読む。長さは必ず残りと比べてから使う。"""

    def __init__(self, payload: bytes):
        if len(payload) < HEADER_SIZE or payload[:2] != CDR_LE:
            raise CdrError("CDR_LEではない")
        self._data = memoryview(payload)[HEADER_SIZE:]
        self._pos = 0

    # ---- 原始型 ----

    def _take(self, size: int, fmt: str) -> Any:
        aligned = (self._pos + size - 1) & ~(size - 1)
        if aligned + size > len(self._data):
            raise CdrError("データが途中で終わっている")
        value = struct.unpack_from(fmt, self._data, aligned)[0]
        self._pos = aligned + size
        return value

    def bool(self) -> bool:
        return self.uint8() != 0

    def int8(self) -> int:
        return self._take(1, "<b")

    def uint8(self) -> int:
        return self._take(1, "<B")

    def uint16(self) -> int:
        return self._take(2, "<H")

    def int32(self) -> int:
        return self._take(4, "<i")

    def uint32(self) -> int:
        return self._take(4, "<I")

    def int64(self) -> int:
        return self._take(8, "<q")

    def float32(self) -> float:
        return self._take(4, "<f")

    def float64(self) -> float:
        return self._take(8, "<d")

    # ---- 組み立て型 ----

    def _bytes(self, size: int) -> bytes:
        if size > len(self._data) - self._pos:
            raise CdrError(f"長さ{size}に対して、残りが{len(self._data) - self._pos}バイトしかない")
        out = bytes(self._data[self._pos:self._pos + size])
        self._pos += size
        return out

    def string(self) -> str:
        raw = self._bytes(self.uint32())
        if raw.endswith(b"\x00"):
            raw = raw[:-1]
        return raw.decode("utf-8", "replace")

    def byte_sequence(self) -> bytes:
        return self._bytes(self.uint32())

    def sequence(self, read: Callable[[], Any]) -> list:
        count = self.uint32()
        # 要素は1バイト以上あるので、残りより多い個数は読めない
        if count > len(self._data) - self._pos:
            raise CdrError(f"要素数{count}に対して、残りが足りない")
        return [read() for _ in range(count)]

    def array(self, read: Callable[[], Any], size: int) -> list:
        """固定長。要素数は書かれていない。"""
        return [read() for _ in range(size)]

    def float64_array(self, size: int) -> list[float]:
        return self.array(self.float64, size)

    def float32_sequence(self) -> list[float]:
        return self.sequence(self.float32)


# ---- 部品 ----

def read_time(r: CdrReader) -> dict:
    return {"sec": r.int32(), "nanosec": r.uint32()}


def read_header(r: CdrReader) -> dict:
    return {"stamp": read_time(r), "frame_id": r.string()}


def read_vector3(r: CdrReader) -> dict:
    return {"x": r.float64(), "y": r.float64(), "z": r.float64()}


def read_quaternion(r: CdrReader) -> dict:
    return {"x": r.float64(), "y": r.float64(), "z": r.float64(), "w": r.float64()}


# ---- メッセージ ----

def read_imu(r: CdrReader) -> dict:
    return {
        "header": read_header(r),
        "orientation": read_quaternion(r),
        "orientation_covariance": r.float64_array(9),
        "angular_velocity": read_vector3(r),
        "angular_velocity_covariance": r.float64_array(9),
        "linear_acceleration": read_vector3(r),
        "linear_acceleration_covariance": r.float64_array(9),
    }


def read_magnetic_field(r: CdrReader) -> dict:
    return {
        "header": read_header(r),
        "magnetic_field": read_vector3(r),
        "magnetic_field_covariance": r.float64_array(9),
    }


def read_fluid_pressure(r: CdrReader) -> dict:
    return {"header": read_header(r), "fluid_pressure": r.float64(), "variance": r.float64()}


def read_illuminance(r: CdrReader) -> dict:
    return {"header": read_header(r), "illuminance": r.float64(), "variance": r.float64()}


def read_nav_sat_fix(r: CdrReader) -> dict:
    return {
        "header": read_header(r),
        "status": {"status": r.int8(), "service": r.uint16()},
        "latitude": r.float64(),
        "longitude": r.float64(),
        "altitude": r.float64(),
        "position_covariance": r.float64_array(9),
        "position_covariance_type": r.uint8(),
    }


def read_battery_state(r: CdrReader) -> dict:
    return {
        "header": read_header(r),
        "voltage": r.float32(),
        "temperature": r.float32(),
        "current": r.float32(),
        "charge": r.float32(),
        "capacity": r.float32(),
        "design_capacity": r.float32(),
        "percentage": r.float32(),
        "power_supply_status": r.uint8(),
        "power_supply_health": r.uint8(),
        "power_supply_technology": r.uint8(),
        "present": r.bool(),
        "cell_voltage": r.float32_sequence(),
        "cell_temperature": r.float32_sequence(),
        "location": r.string(),
        "serial_number": r.string(),
    }


def read_twist_with_covariance_stamped(r: CdrReader) -> dict:
    return {
        "header": read_header(r),
        "twist": {
            "twist": {"linear": read_vector3(r), "angular": read_vector3(r)},
            "covariance": r.float64_array(36),
        },
    }


def _read_diagnostic_status(r: CdrReader) -> dict:
    return {
        "level": r.uint8(),
        "name": r.string(),
        "message": r.string(),
        "hardware_id": r.string(),
        "values": r.sequence(lambda: {"key": r.string(), "value": r.string()}),
    }


def read_diagnostic_array(r: CdrReader) -> dict:
    return {
        "header": read_header(r),
        "status": r.sequence(lambda: _read_diagnostic_status(r)),
    }


#: ROSの型名 → デコーダ。ここに無い型は、VRパネルでは読み飛ばす。
DECODERS: dict[str, Callable[[CdrReader], dict]] = {
    "sensor_msgs/msg/Imu": read_imu,
    "sensor_msgs/msg/MagneticField": read_magnetic_field,
    "sensor_msgs/msg/FluidPressure": read_fluid_pressure,
    "sensor_msgs/msg/Illuminance": read_illuminance,
    "sensor_msgs/msg/NavSatFix": read_nav_sat_fix,
    "sensor_msgs/msg/BatteryState": read_battery_state,
    "geometry_msgs/msg/TwistWithCovarianceStamped": read_twist_with_covariance_stamped,
    "diagnostic_msgs/msg/DiagnosticArray": read_diagnostic_array,
}


def decode(ros_type: str, payload: bytes) -> dict | None:
    """読める型ならdictにする。読まない型ならNone。"""
    reader = DECODERS.get(ros_type)
    return reader(CdrReader(payload)) if reader else None


def stamp_to_seconds(stamp: dict) -> float:
    return stamp["sec"] + stamp["nanosec"] / 1e9


def quaternion_to_rpy(q: dict) -> tuple[float, float, float]:
    """ラジアンのroll（x軸）、pitch（y軸）、yaw（z軸）。ZYX順。"""
    x, y, z, w = q["x"], q["y"], q["z"], q["w"]
    roll = math.atan2(2 * (w * x + y * z), 1 - 2 * (x * x + y * y))
    # asinの外に出ると、真上・真下を向いている
    sin_pitch = max(-1.0, min(1.0, 2 * (w * y - z * x)))
    pitch = math.asin(sin_pitch)
    yaw = math.atan2(2 * (w * z + x * y), 1 - 2 * (y * y + z * z))
    return roll, pitch, yaw
