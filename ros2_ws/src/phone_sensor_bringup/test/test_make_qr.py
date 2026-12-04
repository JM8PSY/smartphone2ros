import json

import pytest

from phone_sensor_bringup.make_qr import build_settings, calibration_from_yaml

OST_YAML = """
image_width: 1280
image_height: 720
camera_name: pixel7a
camera_matrix:
  rows: 3
  cols: 3
  data: [600.1, 0.0, 640.2, 0.0, 601.3, 360.4, 0.0, 0.0, 1.0]
distortion_model: plumb_bob
distortion_coefficients:
  rows: 1
  cols: 5
  data: [0.1, -0.2, 0.001, 0.002, 0.0]
rectification_matrix:
  rows: 3
  cols: 3
  data: [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0]
"""


def test_settings_contain_only_what_was_given():
    # スマホ側は、書いてある項目だけを上書きする
    assert build_settings(router="tcp/10.0.0.2:7447") == {"router": "tcp/10.0.0.2:7447"}


def test_dotted_keys_reach_into_groups():
    settings = build_settings(
        router="tcp/10.0.0.2:7447",
        overrides=["deviceName=pixel7a", "domainId=5", "imu.rateHz=100", "imu.enabled=true", "camera.lens=main"])
    assert settings == {
        "router": "tcp/10.0.0.2:7447", "deviceName": "pixel7a", "domainId": 5,
        "imu": {"rateHz": 100, "enabled": True}, "camera": {"lens": "main"}}


def test_a_settings_file_is_the_base():
    base = {"deviceName": "a", "imu": {"rateHz": 100}}
    assert build_settings(router=None, base=base, overrides=["imu.enabled=false"]) == {
        "deviceName": "a", "imu": {"rateHz": 100, "enabled": False}}
    assert base == {"deviceName": "a", "imu": {"rateHz": 100}}


def test_camera_calibration_output_is_converted():
    calibration = calibration_from_yaml(OST_YAML)
    assert calibration == {
        "width": 1280, "height": 720, "distortionModel": "plumb_bob",
        "d": [0.1, -0.2, 0.001, 0.002, 0.0],
        "k": [600.1, 0.0, 640.2, 0.0, 601.3, 360.4, 0.0, 0.0, 1.0]}
    settings = build_settings(router=None, calibration=calibration)
    assert settings == {"camera": {"calibration": calibration}}
    assert len(json.dumps(settings)) < 1000  # 1枚のQRコードに十分に収まる


def test_a_yaml_that_is_not_a_calibration_is_explained():
    with pytest.raises(SystemExit, match="camera_matrix"):
        calibration_from_yaml("foo: 1")
