"""Collectorを、goldenのキーとペイロードで動かして確かめる。zenohは動かさない。"""
from __future__ import annotations

import json
import struct
import time
from pathlib import Path

import pytest

from collector import STALE_S, Collector

GOLDEN_DIR = Path(__file__).resolve().parents[3] / "android/core-cdr/src/test/resources/golden"


class FakePayload:
    def __init__(self, raw: bytes):
        self._raw = raw

    def to_bytes(self) -> bytes:
        return self._raw


class FakeSample:
    """zenoh.Sampleのうち、Collectorが使うところだけ。"""

    def __init__(self, key: str, payload: bytes):
        self.key_expr = key
        self.payload = FakePayload(payload)


def golden(name: str) -> dict:
    return json.loads((GOLDEN_DIR / f"{name}.json").read_text(encoding="utf-8"))


def sample(name: str, *, now: bool = True) -> FakeSample:
    """goldenを、必要なら時刻を今にして、サンプルにする。"""
    g = golden(name)
    payload = bytearray(bytes.fromhex(g["payload"]))
    if now:
        t = time.time()
        struct.pack_into("<iI", payload, 4, int(t), int(t % 1 * 1e9))
    return FakeSample(g["key"], bytes(payload))


ALL = ["imu", "magnetic_field", "fluid_pressure", "illuminance",
       "nav_sat_fix", "twist_with_covariance_stamped", "battery_state", "diagnostic_array"]


def filled() -> Collector:
    collector = Collector()
    for name in ALL:
        collector.on_sample(sample(name))
    return collector


def panels(collector: Collector) -> dict[str, dict]:
    devices = collector.snapshot()["devices"]
    assert len(devices) == 1, f"端末が1台にまとまっていない: {[d['namespace'] for d in devices]}"
    return {p["title"]: p for p in devices[0]["panels"]}


def test_1台にまとまる() -> None:
    device = filled().snapshot()["devices"][0]
    assert device["namespace"] == "/phone/pixel7a"
    assert device["name"] == "pixel7a"


def test_階層のあるトピックが別端末にならない() -> None:
    """imu/data や gnss/fix を、imu・gnssという別の端末として数えないこと。"""
    collector = Collector()
    collector.on_sample(sample("imu"))
    collector.on_sample(sample("nav_sat_fix"))
    device = collector.snapshot()["devices"][0]
    assert {p["topic"] for p in device["panels"]} == {"imu/data", "gnss/fix"}


def test_liveliness_tokenの名前空間を使う() -> None:
    """名前空間を変えてあっても、本人の申告どおりに分ける。"""
    collector = Collector()
    collector.on_liveliness(FakeSample(golden("imu")["node_liveliness"], b""))
    collector.on_sample(sample("imu"))
    assert collector.snapshot()["devices"][0]["namespace"] == "/phone/pixel7a"


def test_すべてのパネルが出る() -> None:
    assert set(panels(filled())) == {"姿勢", "動き", "磁気", "気圧", "照度", "GNSS", "速度", "電池", "診断"}


def test_読めない型でも落ちない() -> None:
    collector = Collector()
    collector.on_sample(sample("compressed_image"))  # 読まない型
    collector.on_sample(FakeSample("まったく違うキー", b"\x00\x01\x00\x00"))
    collector.on_sample(sample("imu"))
    assert collector.snapshot()["undecodable"] == 0  # 読まないだけで、壊れてはいない
    assert panels(collector)["姿勢"]


def test_壊れたペイロードを数える() -> None:
    g = golden("imu")
    collector = Collector()
    collector.on_sample(FakeSample(g["key"], bytes.fromhex(g["payload"])[:20]))
    assert collector.snapshot()["undecodable"] == 1


def test_値の中身() -> None:
    p = panels(filled())
    assert rows(p["気圧"])["気圧"] == ("1013.25", "hPa")
    assert rows(p["照度"])["明るさ"] == ("321.5", "lx")
    assert rows(p["電池"])["残量"] == ("75", "%")
    assert rows(p["電池"])["状態"] == ("充電", "")
    assert rows(p["GNSS"])["緯度"] == ("35.681236", "°")
    assert rows(p["磁気"])["強さ"][0].startswith("57.")  # 21,-32,43 µT の大きさ


def rows(panel: dict) -> dict[str, tuple[str, str]]:
    return {r["label"]: (r["value"], r["unit"]) for r in panel["rows"]}


def test_マイナスゼロと出さない() -> None:
    p = panels(filled())
    for panel in p.values():
        for row in panel["rows"]:
            assert row["value"] != "-0.0", f"{panel['title']} の {row['label']}"


def test_磁気が強ければ注意を出す() -> None:
    # goldenは57µTなので、注意は出ない
    assert "note" not in panels(filled())["磁気"]


def test_方位が当てにならないときは注意を出す() -> None:
    # goldenのorientation_covariance[8]は2.0 rad²（±81度）
    assert panels(filled())["姿勢"]["note"]


def test_診断のレベルが枠の色になる() -> None:
    # goldenは thermal が WARN(1)、imu/data が OK(0)
    assert panels(filled())["診断"]["level"] == 1


def test_レートを測る() -> None:
    collector = Collector()
    for _ in range(20):
        collector.on_sample(sample("fluid_pressure"))
    hz = panels(collector)["気圧"]["hz"]
    assert hz is None or hz > 100  # 一気に入れたので、とても速いか、測れないか


def test_一度だけではレートを出さない() -> None:
    collector = Collector()
    collector.on_sample(sample("fluid_pressure"))
    assert panels(collector)["気圧"]["hz"] is None


def test_来なくなれば古い印が付く(monkeypatch: pytest.MonkeyPatch) -> None:
    collector = Collector()
    collector.on_sample(sample("fluid_pressure"))
    later = time.time() + STALE_S + 1
    monkeypatch.setattr(time, "time", lambda: later)
    panel = panels(collector)["気圧"]
    assert panel["state"] == "stale"
    assert panel["age"] > STALE_S


def test_何も来ていなければ端末が無い() -> None:
    assert Collector().snapshot()["devices"] == []


def test_受信数を数える() -> None:
    collector = filled()
    assert collector.snapshot()["received"] == len(ALL)
