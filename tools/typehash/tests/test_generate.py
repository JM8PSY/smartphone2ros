import json
from pathlib import Path

import pytest

import generate

GOLDEN = Path(__file__).parents[3] / "android/core-cdr/src/test/resources/golden"


def test_hash_matches_the_key_captured_from_a_real_talker():
    assert generate.type_hash("std_msgs/msg/String") == (
        "RIHS01_df668c740482bbd48fb39d76a70dfd4bd59db1288021743503259e948f6b1a18")


@pytest.mark.parametrize("path", sorted(GOLDEN.glob("*.json")), ids=lambda p: p.stem)
def test_hash_matches_every_golden_key(path):
    golden = json.loads(path.read_text(encoding="utf-8"))
    assert generate.type_hash(golden["ros_type"]) == golden["key"].rsplit("/", 1)[1]


def test_unknown_type_is_an_error():
    with pytest.raises(FileNotFoundError):
        generate.type_hash("std_msgs/msg/NoSuchType")


@pytest.mark.parametrize("ros_type, name", [
    ("std_msgs/msg/String", "STD_MSGS_STRING"),
    ("sensor_msgs/msg/NavSatFix", "SENSOR_MSGS_NAV_SAT_FIX"),
    ("tf2_msgs/msg/TFMessage", "TF2_MSGS_TF_MESSAGE"),
    ("std_msgs/msg/UInt8MultiArray", "STD_MSGS_U_INT8_MULTI_ARRAY"),
])
def test_constant_name_follows_rosidl_file_names(ros_type, name):
    assert generate.constant_name(ros_type) == name


def test_rendered_kotlin_has_one_constant_per_type():
    text = generate.render({"std_msgs/msg/String": "RIHS01_aa", "sensor_msgs/msg/Imu": "RIHS01_bb"})
    assert "object TypeHashes {" in text
    assert '    const val STD_MSGS_STRING = "RIHS01_aa"\n' in text
    assert '    const val SENSOR_MSGS_IMU = "RIHS01_bb"\n' in text


def test_committed_file_is_up_to_date_with_the_installed_messages():
    assert generate.OUTPUT.read_text(encoding="utf-8") == generate.render(
        {t: generate.type_hash(t) for t in generate.TYPES})


def test_every_golden_type_is_generated():
    golden_types = {json.loads(p.read_text(encoding="utf-8"))["ros_type"] for p in GOLDEN.glob("*.json")}
    assert golden_types <= set(generate.TYPES)
