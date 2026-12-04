import math

import pytest

from phone_sensor_bringup.orientation_tf import base_orientation, multiply

S = math.sqrt(0.5)
IDENTITY = (0.0, 0.0, 0.0, 1.0)
YAW_90 = (0.0, 0.0, S, S)
ROLL_90 = (S, 0.0, 0.0, S)


def test_multiply_applies_the_right_one_first():
    # 先にx軸で90度、次にz軸で90度
    assert multiply(YAW_90, ROLL_90) == pytest.approx((0.5, 0.5, 0.5, 0.5))


def test_base_equals_the_phone_when_it_is_not_tilted():
    assert base_orientation(YAW_90, IDENTITY) == pytest.approx(YAW_90)


def test_mounting_is_taken_out():
    # 端末をbase_linkに対してz軸で90度回して付けた。端末が世界で90度向いていれば、baseは正面を向いている
    assert base_orientation(YAW_90, YAW_90) == pytest.approx(IDENTITY)
