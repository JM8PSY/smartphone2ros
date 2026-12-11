"""measure.pyの計算部分（ROSを使わない）。"""
from __future__ import annotations

import re
import statistics


class TopicLog:
    """1つのトピックで受け取ったものの記録。時刻はすべて秒。"""

    def __init__(self):
        self._arrivals: list[float] = []
        self._stamps: list[float] = []
        self._bytes = 0

    def add(self, arrival: float, stamp: float | None, size: int) -> None:
        self._arrivals.append(arrival)
        self._bytes += size
        if stamp is not None:
            self._stamps.append(stamp)

    def summary(self, end: float | None = None, phone_ahead: float = 0.0) -> dict:
        """endは測り終えた時刻。phone_aheadは、端末の時計がPCより進んでいる秒数。"""
        arrivals = self._arrivals
        result = {"count": len(arrivals)}
        if len(arrivals) < 2:
            return result
        times = self._stamps or arrivals
        span = max(times) - min(times)
        until = arrivals if end is None else [*arrivals, end]
        result["rate_hz"] = (len(times) - 1) / span if span > 0 else float("inf")
        result["max_gap_s"] = max(b - a for a, b in zip(until, until[1:]))
        result["kbps"] = self._bytes * 8 / 1000 / (arrivals[-1] - arrivals[0])
        if self._stamps:
            delays = sorted((a - s + phone_ahead) * 1000 for a, s in zip(arrivals, self._stamps))
            result["delay_ms"] = {
                "min": delays[0], "median": statistics.median(delays),
                "p95": delays[int(len(delays) * 0.95)], "max": delays[-1]}
            result["backward_stamps"] = sum(b < a for a, b in zip(self._stamps, self._stamps[1:]))
        return result


class Expectation:
    """`imu/data=200±5%` や `camera/image_raw/compressed>=15` のような合格条件。"""

    _PATTERN = re.compile(r"(?P<topic>[^=>]+)(?:=(?P<rate>[\d.]+)(?:±|\+-)(?P<percent>[\d.]+)%|>=(?P<min>[\d.]+))")

    def __init__(self, topic: str, low: float, high: float):
        self.topic, self.low, self.high = topic, low, high

    @classmethod
    def parse(cls, text: str) -> "Expectation":
        match = cls._PATTERN.fullmatch(text)
        if not match:
            raise ValueError(f"書き方が違う: {text}（例: imu/data=200±5%、camera/image_raw/compressed>=15）")
        if match["min"]:
            return cls(match["topic"], float(match["min"]), float("inf"))
        rate, margin = float(match["rate"]), float(match["percent"]) / 100
        return cls(match["topic"], rate * (1 - margin), rate * (1 + margin))

    def problem(self, summary: dict | None) -> str | None:
        if not summary or "rate_hz" not in summary:
            return f"{self.topic}: 届いていない"
        if not self.low <= summary["rate_hz"] <= self.high:
            return f"{self.topic}: {summary['rate_hz']:.2f}Hz（合格は{self.low:g}から{self.high:g}Hz）"
        return None


def clock_difference(samples: list[tuple[float, float, float]]) -> tuple[float, float]:
    """(PCで送った時刻, 端末の時刻, PCに戻った時刻)から、端末の時計が進んでいる秒数と、その誤差の上限を返す。"""
    sent, phone, returned = min(samples, key=lambda s: s[2] - s[0])
    return phone - (sent + returned) / 2, (returned - sent) / 2


def phone_ahead_for_delays(adb_ahead: float, clock_source: str | None) -> float:
    """遅延を計算するときに、端末の時刻から差し引く量（秒）。

    アプリが時刻をルータ（PC）の時計に合わせている（/diagnosticsのclockのsourceがrouter）なら、
    端末の時計がいくらずれていても時刻には関係しないので、adbで測った差は使わない。
    """
    return 0.0 if clock_source == "router" else adb_ahead
