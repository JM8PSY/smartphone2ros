import math

import pytest

from phone_sensor_bringup.attitude import heading_error_deg, judge, rotate, tilt_error_deg, up_axis

G = 9.81
# 日本あたりの地磁気（テスラ）：水平に北へ30µT、下へ35µT
FIELD_WORLD = (0.0, 30e-6, -35e-6)


def quaternion(axis, degrees):
    """(x, y, z, w)。端末から世界（東、北、上）への回転。"""
    half = math.radians(degrees) / 2
    n = math.sqrt(sum(a * a for a in axis))
    return tuple(a / n * math.sin(half) for a in axis) + (math.cos(half),)


def multiply(a, b):
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return (aw * bx + ax * bw + ay * bz - az * by, aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw, aw * bw - ax * bx - ay * by - az * bz)


def conjugate(q):
    return (-q[0], -q[1], -q[2], q[3])


def measured(q):
    """端末の向きがqのとき、加速度計（重力の反力で上向き）と磁気センサが出す値（端末の座標）。"""
    back = conjugate(q)
    return rotate(back, (0.0, 0.0, G)), rotate(back, FIELD_WORLD)


TILTED = multiply(quaternion((0, 0, 1), 40), multiply(quaternion((1, 0, 0), 25), quaternion((0, 1, 0), -15)))


def test_rotate_turns_east_to_north_by_90_degrees_about_up():
    assert rotate(quaternion((0, 0, 1), 90), (1.0, 0.0, 0.0)) == pytest.approx((0.0, 1.0, 0.0), abs=1e-12)


@pytest.mark.parametrize("q", [(0.0, 0.0, 0.0, 1.0), quaternion((0, 0, 1), 120), TILTED])
def test_a_consistent_orientation_has_no_error(q):
    accel, field = measured(q)
    assert tilt_error_deg(q, accel) == pytest.approx(0.0, abs=1e-6)
    assert heading_error_deg(q, field) == pytest.approx(0.0, abs=1e-6)


def test_a_conjugated_quaternion_is_caught():
    accel, field = measured(TILTED)
    wrong = conjugate(TILTED)
    assert tilt_error_deg(wrong, accel) > 20 or abs(heading_error_deg(wrong, field)) > 20


def test_heading_error_has_a_sign():
    # 姿勢が10度東へずれている（磁気を世界へ回すと、北から西へ10度）
    accel, field = measured((0.0, 0.0, 0.0, 1.0))
    assert heading_error_deg(quaternion((0, 0, 1), 10), field) == pytest.approx(-10.0)


def test_up_axis_says_which_way_the_screen_faces():
    assert up_axis((0.0, 0.0, 0.0, 1.0)) == pytest.approx(1.0)
    assert up_axis(quaternion((1, 0, 0), 180)) == pytest.approx(-1.0)


def test_judge_uses_medians_and_limits():
    accel, field = measured(TILTED)
    good = judge([(TILTED, accel)] * 10, [(TILTED, field)] * 5)
    assert good["problems"] == []
    assert good["samples"] == {"imu": 10, "mag": 5}
    wrong = conjugate(TILTED)
    assert judge([(wrong, accel)] * 10, [(wrong, field)] * 5)["problems"]
    assert judge([], [])["problems"] == ["imu/dataとmagが届かない"]


def test_each_field_reading_gets_the_nearest_orientation():
    from phone_sensor_bringup.attitude import pair
    a, b = (0.0, 0.0, 0.0, 1.0), quaternion((0, 0, 1), 90)
    imu = [(1_000_000_000, a), (1_005_000_000, b)]
    field = (1.0, 2.0, 3.0)
    assert pair(imu, [(1_004_000_000, field), (999_000_000, field), (2_000_000_000, field)]) == [(b, field), (a, field)]


def test_a_disturbed_field_is_not_judged():
    # 実機の机の上：磁気が118µTで、姿勢の方位と55度違った。端末は方位の精度を±90度と出していた
    accel, field = measured(TILTED)
    off = quaternion((0, 0, 1), 55)
    strong = tuple(c * 2.5 for c in field)
    report = judge([(TILTED, accel)] * 10, [(multiply(off, TILTED), strong)] * 5)
    assert report["problems"] == []
    assert "µT" in report["heading_note"]
    report = judge([(TILTED, accel)] * 10, [(multiply(off, TILTED), field)] * 5, yaw_sd_deg=90)
    assert report["problems"] == []
    assert "90" in report["heading_note"]
    assert judge([(TILTED, accel)] * 10, [(multiply(off, TILTED), field)] * 5, yaw_sd_deg=3)["problems"]


def test_the_published_orientation_must_equal_android_s():
    from phone_sensor_bringup.attitude import parse_dumpsys
    text = "\n".join([
        "Game Rotation Vector Sensor: last 10 events",
        "\t 1 (ts=1.0, wall=03:07:32.263) 0.50, 0.00, 0.00, 0.87, ",
        "Rotation Vector Sensor: last 10 events",
        "\t 1 (ts=621901.633458121, wall=03:07:32.263) -0.00, 0.00, 0.91, 0.41, 1.57, ",
        "\t 2 (ts=621901.637677573, wall=03:07:32.267) -0.00, 0.00, 0.92, 0.40, 1.57, ",
        "MMC56X3X Magnetometer: last 10 events",
        "\t 1 (ts=621901.492926135, wall=03:07:32.121) 94.66, 24.77, -64.71, ",
    ])
    android = parse_dumpsys(text)
    assert android == (-0.0, 0.0, 0.92, 0.40)
    accel, _ = measured((0.0, 0.0, 0.0, 1.0))
    published = (-0.0005, 0.001, 0.9162, 0.4007)
    assert judge([(published, accel)], [], android=(published, android))["android_diff"] < 0.01
    # 符号が全部逆でも同じ回転
    negated = tuple(-c for c in published)
    assert judge([(negated, accel)], [], android=(negated, android))["android_diff"] < 0.01
    report = judge([(conjugate(published), accel)], [], android=(conjugate(published), android))
    assert any("Android" in p for p in report["problems"])
    assert parse_dumpsys("nothing here") is None


def test_a_heading_off_by_half_a_turn_is_caught():
    # 中央値だと、-179.5、-179、179、179.5 は0度になってしまう
    accel, field = measured(TILTED)
    mag = [(multiply(quaternion((0, 0, 1), 180 + d), TILTED), field) for d in (-1, -0.5, 0.5, 1)]
    report = judge([(TILTED, accel)] * 10, mag)
    assert abs(report["heading_deg"]) == pytest.approx(180, abs=1)
    assert report["problems"]


def test_a_reading_that_is_not_a_number_fails():
    accel, field = measured(TILTED)
    report = judge([(TILTED, accel)] * 10, [(TILTED, (math.nan, field[1], field[2]))] * 5)
    assert report["problems"] and "heading_note" not in report


def test_dumpsys_parsing_takes_the_newest_event_and_keeps_columns():
    from phone_sensor_bringup.attitude import parse_dumpsys
    text = "\n".join([
        "Rotation Vector Sensor: last 10 events",
        "    2 (ts=20.5, wall=03:07:32.267) 0.00, 0.00, 0.92, 0.40, 1.57, ",
        "    1 (ts=30.5, wall=03:07:32.263) 0.00, 0.10, 0.91, 0.41, nan, ",
        "MMC56X3X Magnetometer: last 10 events",
    ])
    assert parse_dumpsys(text) == (0.0, 0.1, 0.91, 0.41)
    assert parse_dumpsys(text.replace("0.00, 0.10,", "nan, 0.10,")) is None


def test_slow_imu_still_pairs_with_the_field():
    from phone_sensor_bringup.attitude import pair
    q = (0.0, 0.0, 0.0, 1.0)
    imu = [(i * 200_000_000, q) for i in range(10)]  # 5Hz
    assert len(pair(imu, [(300_000_000, (1.0, 2.0, 3.0))])) == 1
