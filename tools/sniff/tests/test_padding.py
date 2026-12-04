from diagnostic_msgs.msg import DiagnosticArray, DiagnosticStatus
from rclpy.serialization import deserialize_message, serialize_message
from sensor_msgs.msg import BatteryState, Imu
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


def test_nan_is_neither_mistaken_for_padding_nor_hides_it():
    # スマホでは測れない値をNaNにする（BatteryStateなど）。NaNは自分自身と等しくないうえ、
    # 仮数部のビットを変えてもNaNのままなので、素朴な比較では両方向に間違える
    message = BatteryState(voltage=float("nan"), percentage=0.5, present=True, cell_voltage=[float("nan")])
    payload = serialize_message(message)
    assert padding_offsets(payload, BatteryState) == [17, 18, 19, 69, 70, 71]  # 空文字列の後の2か所だけ


def test_count_of_an_empty_sequence_at_the_end_is_not_padding():
    # 要素数を増やしても、デシリアライザは残りのデータが足りないことを黙って諦め、同じ（空の）結果を返す
    payload = serialize_message(DiagnosticArray(status=[DiagnosticStatus(hardware_id="abcd")]))
    assert payload[-4:] == bytes(4)
    assert padding_offsets(payload, DiagnosticArray)[-3:] == [len(payload) - 7, len(payload) - 6, len(payload) - 5]
