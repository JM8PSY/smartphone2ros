"""キャプチャしたgoldenが、docs/protocol-notes.mdに書いた仕様と矛盾しないことを確かめる。

ペイロードは、メッセージの値から独立に組んだCDR（下のCdrクラス）とバイト単位で比べる。
"""
import json
import struct
from pathlib import Path

import pytest

from wire import gid_from_liveliness, parse_attachment, parse_data_key, parse_liveliness

GOLDEN = Path(__file__).parents[3] / "android/core-cdr/src/test/resources/golden"
NAMES = ["talker_string", "string", "header", "imu", "nav_sat_fix", "compressed_image", "tf_static"]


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
