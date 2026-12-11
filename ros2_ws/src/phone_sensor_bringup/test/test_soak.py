import pytest

from phone_sensor_bringup.soak import judge, print_report, slope_per_hour


def minute(i, rate=200.0, gap=0.02, native=30.0, dropped=0, uptime=None):
    return {
        "time": i * 60.0,
        "topics": {"imu/data": {"count": int(rate * 60), "rate_hz": rate, "max_gap_s": gap}},
        "app": {"uptime_s": uptime if uptime is not None else i * 60, "java_heap_mb": 12.0, "native_heap_mb": native},
        "thermal": {"status": 0, "battery_c": 35.0},
        "dropped": {"imu/data": dropped},
    }


def test_slope_is_a_least_squares_fit_per_hour():
    assert slope_per_hour([(0, 10.0), (1800, 11.0), (3600, 12.0)]) == pytest.approx(2.0)
    assert slope_per_hour([(0, 10.0)]) == 0.0


def test_a_steady_run_has_no_problems():
    report = judge([minute(i) for i in range(120)])
    assert report["problems"] == []
    assert report["hours"] == pytest.approx(2.0, abs=0.02)
    assert report["topics"]["imu/data"]["messages"] == 120 * 12000


def test_a_memory_leak_is_found():
    report = judge([minute(i, native=30 + i * 0.5) for i in range(180)])
    assert any("native_heap_mb" in p for p in report["problems"])


def test_a_short_run_says_memory_was_not_judged():
    # 30分では、始めのしばらく（WARM_UP_S）を除くと何も残らない。黙って合格にしない
    report = judge([minute(i, native=30 + i * 0.5) for i in range(30)])
    assert report["memory_judged"] is False
    assert judge([minute(i) for i in range(120)])["memory_judged"] is True


def test_impossible_zero_readings_are_ignored():
    # 始め直した直後に、native_heap_mbが一度だけ0と出たことがある
    rows = [minute(i) for i in range(120)]
    rows[100]["app"]["native_heap_mb"] = 0.0
    assert judge(rows)["problems"] == []


def test_a_value_that_is_never_read_is_not_judged():
    assert judge([minute(i, native=0.0) for i in range(180)])["memory_judged"] is False


def test_a_run_without_diagnostics_says_so(capsys):
    rows = [minute(i) for i in range(120)]
    for row in rows:
        del row["app"]
    print_report(judge(rows))
    assert "診断" in capsys.readouterr().out


def test_warming_up_at_the_start_is_not_a_leak():
    report = judge([minute(i, native=30 + min(i, 20) * 2) for i in range(240)])
    assert report["problems"] == []


def test_long_silence_and_restart_are_found():
    rows = [minute(i) for i in range(60)] + [minute(60, gap=45.0)] + [minute(61 + i, uptime=i * 60) for i in range(60)]
    problems = judge(rows)["problems"]
    assert any("45.0" in p for p in problems)
    assert any("再起動" in p for p in problems)


def test_a_minute_without_the_topic_is_a_silence():
    rows = [minute(i) for i in range(10)]
    rows[5]["topics"]["imu/data"] = {"count": 0}
    assert any("届かなかった" in p for p in judge(rows)["problems"])


def test_drops_are_the_difference_from_the_start():
    report = judge([minute(i, dropped=100 + i) for i in range(11)])
    assert report["topics"]["imu/data"]["dropped"] == 10


def test_topics_that_only_speak_when_something_happens_may_be_silent():
    # Wi-Fiスキャンは、画面が消えているとAndroidに間隔を空けられる。シリアルは、相手が送らなければ何も来ない
    rows = [minute(i) for i in range(10)]
    for i, row in enumerate(rows):
        row["topics"]["wifi/scan"] = {"count": 2, "rate_hz": 0.1, "max_gap_s": 55.0} if i % 3 else {"count": 0}
    assert judge(rows)["problems"] == []
    assert judge(rows)["topics"]["wifi/scan"]["silent_minutes"] == 4
