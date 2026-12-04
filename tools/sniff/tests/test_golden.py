"""キャプチャしたgoldenが、docs/protocol-notes.mdに書いた仕様と矛盾しないことを確かめる。

ペイロードは、メッセージの値から独立に組んだCDR（下のCdrクラス）とバイト単位で比べる。
"""
import json
import struct
from pathlib import Path

import pytest

from wire import gid_from_liveliness, parse_attachment, parse_data_key, parse_liveliness

GOLDEN = Path(__file__).parents[3] / "android/core-cdr/src/test/resources/golden"
NAMES = sorted(p.stem for p in GOLDEN.glob("*.json"))


class Cdr:
    """XCDR1（PLAIN_CDR）、リトルエンディアン。アラインメントは4バイトのヘッダの直後を0とする。"""

    def __init__(self):
        self.body = bytearray()
        self.padding = []  # ペイロード先頭からの位置
        self.padded_sizes = set()  # 実際に詰め物が要った型のサイズ

    def prim(self, fmt, *values):
        size = struct.calcsize("<" + fmt)
        for v in values:
            while len(self.body) % size:
                self.padded_sizes.add(size)
                self.padding.append(4 + len(self.body))
                self.body.append(0)
            self.body += struct.pack("<" + fmt, v)

    def string(self, s):
        raw = s.encode() + b"\0"
        self.prim("I", len(raw))
        self.body += raw

    def header(self, h):
        self.prim("i", h["stamp"]["sec"])
        self.prim("I", h["stamp"]["nanosec"])
        self.string(h["frame_id"])

    def xyz(self, v, names="xyz"):
        self.prim("d", *(v[n] for n in names))

    def pose(self, p):
        self.xyz(p["position"])
        self.xyz(p["orientation"], "xyzw")

    def twist(self, t):
        self.xyz(t["linear"])
        self.xyz(t["angular"])

    def payload(self):
        return b"\x00\x01\x00\x00" + bytes(self.body)


def encode(ros_type, m):
    c = Cdr()
    if ros_type == "std_msgs/msg/String":
        c.string(m["data"])
    elif ros_type == "std_msgs/msg/Header":
        c.header(m)
    elif ros_type == "sensor_msgs/msg/Imu":
        c.header(m["header"])
        c.xyz(m["orientation"], "xyzw")
        c.prim("d", *m["orientation_covariance"])
        c.xyz(m["angular_velocity"])
        c.prim("d", *m["angular_velocity_covariance"])
        c.xyz(m["linear_acceleration"])
        c.prim("d", *m["linear_acceleration_covariance"])
    elif ros_type == "sensor_msgs/msg/NavSatFix":
        c.header(m["header"])
        c.prim("b", m["status"]["status"])
        c.prim("H", m["status"]["service"])
        c.prim("d", m["latitude"], m["longitude"], m["altitude"], *m["position_covariance"])
        c.prim("B", m["position_covariance_type"])
    elif ros_type == "sensor_msgs/msg/CompressedImage":
        c.header(m["header"])
        c.string(m["format"])
        c.prim("I", len(m["data"]))
        c.body += bytes(m["data"])
    elif ros_type == "tf2_msgs/msg/TFMessage":
        c.prim("I", len(m["transforms"]))
        for t in m["transforms"]:
            c.header(t["header"])
            c.string(t["child_frame_id"])
            c.xyz(t["transform"]["translation"])
            c.xyz(t["transform"]["rotation"], "xyzw")
    elif ros_type == "sensor_msgs/msg/MagneticField":
        c.header(m["header"])
        c.xyz(m["magnetic_field"])
        c.prim("d", *m["magnetic_field_covariance"])
    elif ros_type == "sensor_msgs/msg/FluidPressure":
        c.header(m["header"])
        c.prim("d", m["fluid_pressure"], m["variance"])
    elif ros_type == "sensor_msgs/msg/Illuminance":
        c.header(m["header"])
        c.prim("d", m["illuminance"], m["variance"])
    elif ros_type == "geometry_msgs/msg/TwistWithCovarianceStamped":
        c.header(m["header"])
        c.twist(m["twist"]["twist"])
        c.prim("d", *m["twist"]["covariance"])
    elif ros_type == "sensor_msgs/msg/CameraInfo":
        c.header(m["header"])
        c.prim("I", m["height"], m["width"])
        c.string(m["distortion_model"])
        c.prim("I", len(m["d"]))
        c.prim("d", *m["d"], *m["k"], *m["r"], *m["p"])
        c.prim("I", m["binning_x"], m["binning_y"])
        c.prim("I", *(m["roi"][k] for k in ("x_offset", "y_offset", "height", "width")))
        c.prim("?", m["roi"]["do_rectify"])
    elif ros_type == "sensor_msgs/msg/BatteryState":
        c.header(m["header"])
        c.prim("f", *(m[k] for k in (
            "voltage", "temperature", "current", "charge", "capacity", "design_capacity", "percentage")))
        c.prim("B", m["power_supply_status"], m["power_supply_health"], m["power_supply_technology"])
        c.prim("?", m["present"])
        for k in ("cell_voltage", "cell_temperature"):
            c.prim("I", len(m[k]))
            c.prim("f", *m[k])
        c.string(m["location"])
        c.string(m["serial_number"])
    elif ros_type == "diagnostic_msgs/msg/DiagnosticArray":
        c.header(m["header"])
        c.prim("I", len(m["status"]))
        for s in m["status"]:
            c.prim("B", ord(s["level"]))  # byte型は1文字の文字列になる
            c.string(s["name"])
            c.string(s["message"])
            c.string(s["hardware_id"])
            c.prim("I", len(s["values"]))
            for v in s["values"]:
                c.string(v["key"])
                c.string(v["value"])
    elif ros_type == "std_msgs/msg/Bool":
        c.prim("?", m["data"])
    elif ros_type == "std_msgs/msg/Int32":
        c.prim("i", m["data"])
    elif ros_type == "std_msgs/msg/UInt8MultiArray":
        c.prim("I", len(m["layout"]["dim"]))
        for d in m["layout"]["dim"]:
            c.string(d["label"])
            c.prim("I", d["size"], d["stride"])
        c.prim("I", m["layout"]["data_offset"], len(m["data"]))
        c.body += bytes(m["data"])
    elif ros_type == "geometry_msgs/msg/PoseStamped":
        c.header(m["header"])
        c.pose(m["pose"])
    elif ros_type == "nav_msgs/msg/Odometry":
        c.header(m["header"])
        c.string(m["child_frame_id"])
        c.pose(m["pose"]["pose"])
        c.prim("d", *m["pose"]["covariance"])
        c.twist(m["twist"]["twist"])
        c.prim("d", *m["twist"]["covariance"])
    elif ros_type == "phone_sensor_msgs/msg/BleScan":
        c.header(m["header"])
        c.prim("I", len(m["devices"]))
        for d in m["devices"]:
            c.prim("i", d["last_seen"]["sec"])
            c.prim("I", d["last_seen"]["nanosec"])
            c.string(d["address"])
            c.string(d["name"])
            c.prim("h", d["rssi"])
            c.prim("b", d["tx_power"])
            c.prim("I", len(d["advertisement"]))
            c.body += bytes(d["advertisement"])
    elif ros_type == "phone_sensor_msgs/msg/WifiScan":
        c.header(m["header"])
        c.prim("I", len(m["access_points"]))
        for a in m["access_points"]:
            c.prim("i", a["last_seen"]["sec"])
            c.prim("I", a["last_seen"]["nanosec"])
            c.string(a["ssid"])
            c.string(a["bssid"])
            c.prim("h", a["rssi"])
            c.prim("H", a["frequency"])
    elif ros_type == "phone_sensor_msgs/msg/GnssRaw":
        c.header(m["header"])
        c.prim("q", m["time_ns"], m["full_bias_ns"])
        c.prim("d", m["bias_ns"], m["drift_nsps"])
        c.prim("I", m["hardware_clock_discontinuity_count"], len(m["measurements"]))
        for g in m["measurements"]:
            c.prim("B", g["constellation"])
            c.prim("i", g["svid"])
            c.prim("I", g["state"])
            c.prim("q", g["received_sv_time_ns"], g["received_sv_time_uncertainty_ns"])
            c.prim("d", *(g[k] for k in (
                "time_offset_ns", "cn0_dbhz", "pseudorange_rate_mps", "pseudorange_rate_uncertainty_mps")))
            c.prim("I", g["accumulated_delta_range_state"])
            c.prim("d", *(g[k] for k in (
                "accumulated_delta_range_m", "accumulated_delta_range_uncertainty_m", "carrier_frequency_hz")))
            c.prim("B", g["multipath_indicator"])
    elif ros_type == "sensor_msgs/msg/Image":
        c.header(m["header"])
        c.prim("I", m["height"], m["width"])
        c.string(m["encoding"])
        c.prim("B", m["is_bigendian"])
        c.prim("I", m["step"], len(m["data"]))
        c.body += bytes(m["data"])
    else:
        raise AssertionError(f"未対応の型: {ros_type}")
    return c


@pytest.fixture(params=NAMES)
def golden(request):
    return load(request.param)


def load(name):
    return json.loads((GOLDEN / f"{name}.json").read_text(encoding="utf-8"))


def test_payload_matches_independent_cdr_encoding(golden):
    cdr = encode(golden["ros_type"], golden["message"])
    assert cdr.payload().hex() == golden["payload"]
    assert cdr.padding == golden["padding"]


def test_goldens_exercise_the_alignment_of_every_primitive_size():
    # どれかが欠けると、そのサイズのアラインメントを忘れた実装でもgoldenを全部通ってしまう
    goldens = [load(name) for name in NAMES]
    sizes = set().union(*(encode(g["ros_type"], g["message"]).padded_sizes for g in goldens))
    assert sizes == {2, 4, 8}


def test_attachment_gid_matches_the_publisher_token(golden):
    attachment = parse_attachment(bytes.fromhex(golden["attachment"]))
    assert attachment.gid == gid_from_liveliness(golden["liveliness"])
    assert attachment.sequence_number >= 1


def test_data_key_and_tokens_describe_the_same_publisher(golden):
    key = parse_data_key(golden["key"])
    pub = parse_liveliness(golden["liveliness"])
    node = parse_liveliness(golden["node_liveliness"])
    assert pub.kind == "MP" and node.kind == "NN"
    assert (key.domain_id, key.topic, key.type_name, key.type_hash) == (
        pub.domain_id, pub.topic, pub.type_name, pub.type_hash)
    assert (node.session_id, node.node_id, node.namespace, node.node_name) == (
        pub.session_id, pub.node_id, pub.namespace, pub.node_name)
    package, _, name = golden["ros_type"].split("/")
    assert key.type_name == f"{package}::msg::dds_::{name}_"
