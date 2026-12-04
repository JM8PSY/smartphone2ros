"""期待値はすべて、demo_nodes_cppのtalker/listenerからの実キャプチャ（rmw_zenoh_cpp 0.2.13）。"""
import pytest

from wire import gid_from_liveliness, parse_attachment, parse_data_key, parse_liveliness

ZID = "411622fdb224a13241ead48e7f7660e8"
STRING_HASH = "RIHS01_df668c740482bbd48fb39d76a70dfd4bd59db1288021743503259e948f6b1a18"
TALKER_NODE = f"@ros2_lv/0/{ZID}/0/0/NN/%/%/talker"
TALKER_PUB = (
    f"@ros2_lv/0/{ZID}/0/11/MP/%/%/talker/%chatter/std_msgs::msg::dds_::String_/{STRING_HASH}/::,7:,:,:,,"
)
TALKER_ATTACHMENT = bytes.fromhex("01000000000000000c6fbf41b819ee1810bf7592771e0958b7cf738733eeddf848")


def test_data_key():
    k = parse_data_key(f"0/chatter/std_msgs::msg::dds_::String_/{STRING_HASH}")
    assert (k.domain_id, k.topic, k.type_name, k.type_hash) == (
        0, "/chatter", "std_msgs::msg::dds_::String_", STRING_HASH)


def test_data_key_keeps_every_level_of_a_namespaced_topic():
    k = parse_data_key(f"0/phone/pixel7a/imu/data/sensor_msgs::msg::dds_::Imu_/{STRING_HASH}")
    assert k.topic == "/phone/pixel7a/imu/data"


def test_data_key_rejects_a_key_without_type_hash():
    with pytest.raises(ValueError):
        parse_data_key("0/chatter/std_msgs::msg::dds_::String_")


def test_node_liveliness_has_no_topic_fields():
    t = parse_liveliness(TALKER_NODE)
    assert (t.domain_id, t.session_id, t.node_id, t.entity_id, t.kind) == (0, ZID, "0", "0", "NN")
    assert (t.enclave, t.namespace, t.node_name) == ("/", "/", "talker")
    assert t.topic is None and t.qos is None


def test_publisher_liveliness():
    t = parse_liveliness(TALKER_PUB)
    assert (t.node_id, t.entity_id, t.kind, t.node_name) == ("0", "11", "MP", "talker")
    assert (t.topic, t.type_name, t.type_hash, t.qos) == (
        "/chatter", "std_msgs::msg::dds_::String_", STRING_HASH, "::,7:,:,:,,")


@pytest.mark.parametrize("key", [
    "0/chatter/x/y",
    f"@ros2_lv/0/{ZID}/0/0/NN/%/%",
    f"@ros2_lv/0/{ZID}/0/11/MP/%/%/talker/%chatter",
])
def test_liveliness_rejects_malformed_keys(key):
    with pytest.raises(ValueError):
        parse_liveliness(key)


def test_attachment():
    a = parse_attachment(TALKER_ATTACHMENT)
    assert a.sequence_number == 1
    assert a.source_timestamp_ns == int.from_bytes(bytes.fromhex("0c6fbf41b819ee18"), "little")
    assert a.source_timestamp_ns // 10**9 == 1796401580
    assert a.gid.hex() == "bf7592771e0958b7cf738733eeddf848"


@pytest.mark.parametrize("raw", [
    TALKER_ATTACHMENT[:-1],
    TALKER_ATTACHMENT + b"\x00",
    TALKER_ATTACHMENT[:16] + b"\x0f" + TALKER_ATTACHMENT[17:],
])
def test_attachment_rejects_unexpected_layout(raw):
    with pytest.raises(ValueError):
        parse_attachment(raw)


def test_gid_is_derived_from_the_publisher_liveliness_key():
    assert gid_from_liveliness(TALKER_PUB) == parse_attachment(TALKER_ATTACHMENT).gid
