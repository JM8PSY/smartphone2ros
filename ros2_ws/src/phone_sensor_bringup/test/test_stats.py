import pytest

from phone_sensor_bringup.stats import Expectation, TopicLog, clock_difference, phone_ahead_for_delays


def log(stamps, delays=0.0):
    delays = delays if isinstance(delays, list) else [delays] * len(stamps)
    result = TopicLog()
    for stamp, delay in zip(stamps, delays):
        result.add(arrival=stamp + delay, stamp=stamp, size=100)
    return result


def test_rate_comes_from_the_stamps():
    summary = log([i / 200 for i in range(401)]).summary()
    assert summary["count"] == 401
    assert summary["rate_hz"] == pytest.approx(200)


def test_gap_is_the_longest_silence_between_arrivals():
    assert log([0, 0.1, 0.2, 1.2, 1.3]).summary()["max_gap_s"] == pytest.approx(1.0)


def test_silence_at_the_end_counts_as_a_gap():
    assert log([0, 0.1, 0.2]).summary(end=5.2)["max_gap_s"] == pytest.approx(5.0)


def test_delay_is_corrected_by_the_clock_difference():
    # 端末の時計が3秒進んでいると、届いた時刻のほうが前に見える
    summary = log([10, 11, 12], [-2.99, -2.98, -2.90]).summary(phone_ahead=3.0)
    assert summary["delay_ms"]["median"] == pytest.approx(20)
    assert summary["delay_ms"]["max"] == pytest.approx(100)


def test_out_of_order_stamps_are_counted():
    assert log([1.0, 1.1, 1.05, 1.2]).summary()["backward_stamps"] == 1


def test_messages_without_a_header_still_have_a_rate():
    result = TopicLog()
    for i in range(11):
        result.add(arrival=i / 10, stamp=None, size=1)
    summary = result.summary()
    assert summary["rate_hz"] == pytest.approx(10)
    assert "delay_ms" not in summary


def test_expectation_checks_the_rate_within_a_tolerance():
    expectation = Expectation.parse("imu/data=200±5%")
    assert (expectation.topic, expectation.low, expectation.high) == ("imu/data", 190, 210)
    assert expectation.problem({"rate_hz": 195}) is None
    assert "180" in expectation.problem({"rate_hz": 180})
    assert "届いていない" in expectation.problem(None)
    assert Expectation.parse("camera/image_raw/compressed>=15").problem({"rate_hz": 30}) is None


def test_clock_difference_uses_the_fastest_round_trip():
    # (送った時刻, 端末の時刻, 戻った時刻)。往復が速いほど誤差が小さい
    samples = [(0.0, 5.5, 1.0), (10.0, 15.01, 10.02), (20.0, 25.4, 20.6)]
    difference, error = clock_difference(samples)
    assert difference == pytest.approx(5.0)
    assert error == pytest.approx(0.01)


def test_adb_correction_is_skipped_when_the_phone_follows_the_pc_clock():
    # 端末の時計が3年ずれていても、アプリがルータ（PC）の時計で時刻を付けていれば、補正すると逆に狂う
    assert phone_ahead_for_delays(-102823291.9, "router") == 0.0
    assert phone_ahead_for_delays(0.25, "phone") == 0.25
    assert phone_ahead_for_delays(0.25, None) == 0.25  # 診断が届かない古いアプリ
