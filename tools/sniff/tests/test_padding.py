from rclpy.serialization import deserialize_message
from sensor_msgs.msg import Imu
from std_msgs.msg import String

from padding import padding_offsets, zero_padding

# rmw_zenohからの実キャプチャの先頭部分。frame_idの後の3バイト（6f6e65）はゴミ
CAPTURED_IMU_HEAD = bytes.fromhex(
    "0001000000f1536515cd5b0711000000706978656c37615f696d755f6c696e6b006f6e65")
CAPTURED_IMU = CAPTURED_IMU_HEAD + bytes(37 * 8)


def test_garbage_after_frame_id_is_found_as_padding():
    assert padding_offsets(CAPTURED_IMU, Imu) == [33, 34, 35]


def test_message_without_alignment_gaps_has_no_padding():
    assert padding_offsets(bytes.fromhex("000100000f00000048656c6c6f20576f726c643a203100"), String) == []


def test_zeroing_padding_keeps_the_message():
    cleaned = zero_padding(CAPTURED_IMU, [33, 34, 35])
    assert cleaned[33:36] == b"\0\0\0" and len(cleaned) == len(CAPTURED_IMU)
    assert deserialize_message(cleaned, Imu) == deserialize_message(CAPTURED_IMU, Imu)
