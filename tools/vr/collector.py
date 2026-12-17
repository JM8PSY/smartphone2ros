"""zenohを直接購読して、VRパネルに出す値を作る。

PCにROS 2は要らない（rclpyもrmw_zenohも使わない）。スマホが流しているのと同じキー・同じCDRを、
そのまま読む。ROS 2のノードは増やさないので、`ros2 node list`にも出ない。
"""
from __future__ import annotations

import math
import sys
import threading
import time
from collections import deque
from dataclasses import dataclass, field
from pathlib import Path

import zenoh

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "sniff"))
from wire import parse_data_key, parse_liveliness  # noqa: E402

from cdr import CdrError, decode, quaternion_to_rpy, stamp_to_seconds  # noqa: E402

#: レートを測る窓。短いと1Hzのトピックが測れない
RATE_WINDOW_S = 5.0
#: これだけ届かなければ、古い値として灰色にする
STALE_S = 3.0
#: 海面気圧（hPa）。気圧から高さを出すときの基準
SEA_LEVEL_HPA = 1013.25


def _hz(times: deque[float], now: float) -> float | None:
    while times and now - times[0] > RATE_WINDOW_S:
        times.popleft()
    if len(times) < 2:
        return None
    span = times[-1] - times[0]
    return (len(times) - 1) / span if span > 0 else None


def _deg(rad: float) -> float:
    return math.degrees(rad)


def _std_deg(variance: float) -> float | None:
    """分散（rad²）を標準偏差（度）に。負なら「分からない」の印。"""
    return None if variance < 0 else math.degrees(math.sqrt(variance))


@dataclass
class Topic:
    """1つのトピックの、最後に届いたもの。"""
    name: str
    ros_type: str
    message: dict | None = None
    received_at: float = 0.0
    count: int = 0
    errors: int = 0
    _times: deque[float] = field(default_factory=lambda: deque(maxlen=512))

    def hz(self, now: float) -> float | None:
        return _hz(self._times, now)


class Collector:
    """届いたサンプルをためて、いつでもスナップショットを出せるようにする。"""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._topics: dict[tuple[str, str], Topic] = {}  # (名前空間, トピック名) → Topic
        self._namespaces: set[str] = set()  # liveliness tokenから分かったノードの名前空間
        self.started_at = time.time()
        self.total = 0
        self.undecodable = 0

    # ---- 入口 ----

    def on_liveliness(self, sample: "zenoh.Sample") -> None:
        """ノードの名前空間を、本人の申告（liveliness token）から覚える。"""
        try:
            node = parse_liveliness(str(sample.key_expr))
        except ValueError:
            return
        if node.namespace and node.namespace != "/":
            with self._lock:
                self._namespaces.add(node.namespace.rstrip("/"))

    def _split(self, topic: str) -> tuple[str, str]:
        """トピックを（名前空間、その中での名前）に分ける。`imu/data`のように階層があってもよい。"""
        for namespace in sorted(self._namespaces, key=len, reverse=True):
            if topic.startswith(namespace + "/"):
                return namespace, topic[len(namespace) + 1:]
        # liveliness tokenがまだ来ていないとき。既定の `/phone/<端末名>` を当てにする
        parts = topic.strip("/").split("/")
        if parts[0] == "phone" and len(parts) > 2:
            return f"/phone/{parts[1]}", "/".join(parts[2:])
        return "/", topic.strip("/")

    def on_sample(self, sample: "zenoh.Sample") -> None:
        try:
            key = parse_data_key(str(sample.key_expr))
        except ValueError:
            return  # liveliness tokenなど、トピックのデータでないもの
        ros_type = key.type_name.replace("::msg::dds_::", "/msg/").rstrip("_")
        now = time.time()
        with self._lock:
            self.total += 1
            namespace, short = self._split(key.topic)
            topic = self._topics.setdefault((namespace, short), Topic(short, ros_type))
            topic.count += 1
            topic._times.append(now)
            topic.received_at = now
            try:
                message = decode(ros_type, sample.payload.to_bytes())
            except CdrError:
                topic.errors += 1
                self.undecodable += 1
                return
            if message is not None:
                topic.message = message

    # ---- 出口 ----

    def snapshot(self) -> dict:
        now = time.time()
        with self._lock:
            namespaces = sorted({ns for ns, _ in self._topics})
            topics = {k: v for k, v in self._topics.items()}
            total, undecodable = self.total, self.undecodable
        devices = [self._device(ns, topics, now) for ns in namespaces if ns.startswith("/phone")]
        if not devices:  # 名前空間を変えている場合も、何か見せる
            devices = [self._device(ns, topics, now) for ns in namespaces]
        return {
            "time": now,
            "uptime": now - self.started_at,
            "received": total,
            "undecodable": undecodable,
            "devices": devices,
        }

    def _device(self, namespace: str, topics: dict, now: float) -> dict:
        def get(name: str) -> Topic | None:
            return topics.get((namespace, name))

        panels = []
        for build in (self._attitude, self._motion, self._magnetic, self._pressure,
                      self._light, self._gnss, self._velocity, self._battery):
            panel = build(get, now)
            if panel:
                panels.append(panel)
        panels.extend(self._diagnostics(namespace, topics, now))
        return {"name": namespace.rpartition("/")[2] or namespace, "namespace": namespace, "panels": panels}

    # ---- パネルごと ----

    @staticmethod
    def _shell(topic: Topic | None, now: float, title: str, rows: list[dict]) -> dict | None:
        if topic is None or topic.message is None:
            return None
        age = now - topic.received_at
        hz = topic.hz(now)
        lag = None
        stamp = topic.message.get("header", {}).get("stamp")
        if stamp:
            lag = now - stamp_to_seconds(stamp)
        return {
            "title": title,
            "topic": topic.name,
            "rows": rows,
            "hz": hz,
            "age": age,
            "lag": lag,
            "state": "stale" if age > STALE_S else "ok",
        }

    @staticmethod
    def _row(label: str, value, unit: str = "", digits: int = 2) -> dict:
        if value is None:
            text = "—"
        elif isinstance(value, float):
            text = "NaN" if math.isnan(value) else f"{value:.{digits}f}"
            if text.startswith("-") and float(text) == 0.0:
                text = text[1:]  # 「-0.0」と出さない
        else:
            text = str(value)
        return {"label": label, "value": text, "unit": unit}

    def _attitude(self, get, now: float) -> dict | None:
        topic = get("imu/data")
        if topic is None or topic.message is None or "orientation" not in topic.message:
            return None
        m = topic.message
        cov = m["orientation_covariance"]
        roll, pitch, yaw = quaternion_to_rpy(m["orientation"])
        yaw_std = _std_deg(cov[8]) if cov[0] >= 0 else None
        rows = [
            self._row("roll", _deg(roll), "°", 1),
            self._row("pitch", _deg(pitch), "°", 1),
            self._row("yaw", _deg(yaw), "°", 1),
            self._row("yawの精度", yaw_std if yaw_std is None else f"±{yaw_std:.0f}", "°"),
        ]
        panel = self._shell(topic, now, "姿勢", rows)
        if panel and yaw_std is not None and yaw_std > 30:
            panel["note"] = "磁気が乱れていて、方位が当てにならない"
        return panel

    def _motion(self, get, now: float) -> dict | None:
        topic = get("imu/data")
        if topic is None or topic.message is None:
            return None
        g, a = topic.message["angular_velocity"], topic.message["linear_acceleration"]
        norm = math.sqrt(a["x"] ** 2 + a["y"] ** 2 + a["z"] ** 2)
        rows = [
            self._row("角速度 x", g["x"], "rad/s"),
            self._row("角速度 y", g["y"], "rad/s"),
            self._row("角速度 z", g["z"], "rad/s"),
            self._row("加速度の大きさ", norm, "m/s²"),
        ]
        return self._shell(topic, now, "動き", rows)

    def _magnetic(self, get, now: float) -> dict | None:
        topic = get("mag")
        if topic is None or topic.message is None:
            return None
        f = topic.message["magnetic_field"]
        # Teslaで来る。µTのほうが読みやすい
        x, y, z = (v * 1e6 for v in (f["x"], f["y"], f["z"]))
        strength = math.sqrt(x * x + y * y + z * z)
        rows = [
            self._row("x", x, "µT", 1), self._row("y", y, "µT", 1), self._row("z", z, "µT", 1),
            self._row("強さ", strength, "µT", 1),
        ]
        panel = self._shell(topic, now, "磁気", rows)
        if panel and strength > 80:
            panel["note"] = "地磁気（約50µT）より強い。鉄やPCが近い"
        return panel

    def _pressure(self, get, now: float) -> dict | None:
        topic = get("pressure")
        if topic is None or topic.message is None:
            return None
        hpa = topic.message["fluid_pressure"] / 100.0
        # 国際標準大気の式。気圧計の高さの目安
        altitude = 44330.0 * (1 - (hpa / SEA_LEVEL_HPA) ** 0.1903) + 0.0 if hpa > 0 else None
        rows = [self._row("気圧", hpa, "hPa", 2), self._row("高さの目安", altitude, "m", 1)]
        return self._shell(topic, now, "気圧", rows)

    def _light(self, get, now: float) -> dict | None:
        topic = get("illuminance")
        if topic is None or topic.message is None:
            return None
        return self._shell(topic, now, "照度", [self._row("明るさ", topic.message["illuminance"], "lx", 1)])

    def _gnss(self, get, now: float) -> dict | None:
        topic = get("gnss/fix")
        if topic is None or topic.message is None or "latitude" not in topic.message:
            return None
        m = topic.message
        cov = m["position_covariance"]
        horizontal = math.sqrt(max(cov[0], 0.0)) if cov[0] >= 0 else None
        status = {-1: "測位なし", 0: "測位", 1: "SBAS", 2: "GBAS"}.get(m["status"]["status"], "?")
        rows = [
            self._row("緯度", m["latitude"], "°", 6),
            self._row("経度", m["longitude"], "°", 6),
            self._row("楕円体高", m["altitude"], "m", 1),
            self._row("水平精度", horizontal, "m", 1),
            self._row("状態", status),
        ]
        return self._shell(topic, now, "GNSS", rows)

    def _velocity(self, get, now: float) -> dict | None:
        topic = get("gnss/vel")
        if topic is None or topic.message is None or "twist" not in topic.message:
            return None
        v = topic.message["twist"]["twist"]["linear"]
        speed = math.sqrt(v["x"] ** 2 + v["y"] ** 2)
        # x=東、y=北。北を0度として時計回り
        course = (math.degrees(math.atan2(v["x"], v["y"])) + 360) % 360
        rows = [
            self._row("対地速度", speed, "m/s"),
            self._row("時速", speed * 3.6, "km/h", 1),
            self._row("進む向き", course if speed > 0.3 else None, "°", 0),
        ]
        return self._shell(topic, now, "速度", rows)

    def _battery(self, get, now: float) -> dict | None:
        topic = get("battery")
        if topic is None or topic.message is None or "percentage" not in topic.message:
            return None
        m = topic.message
        status = {0: "不明", 1: "放電", 2: "充電", 3: "非充電", 4: "満充電"}.get(m["power_supply_status"], "?")
        rows = [
            self._row("残量", m["percentage"] * 100, "%", 0),
            self._row("電圧", m["voltage"], "V", 3),
            self._row("温度", m["temperature"], "°C", 1),
            self._row("電流", m["current"], "A", 3),
            self._row("状態", status),
        ]
        panel = self._shell(topic, now, "電池", rows)
        if panel and not math.isnan(m["temperature"]) and m["temperature"] > 40:
            panel["note"] = "熱い。充電しながらだと、端末が性能を落とす"
        return panel

    def _diagnostics(self, namespace: str, topics: dict, now: float) -> list[dict]:
        """/diagnosticsは名前空間の外に出るので、hardware_idで端末を見分ける。"""
        topic = topics.get(("/", "diagnostics"))
        if topic is None or topic.message is None:
            return []
        device = namespace.rpartition("/")[2]
        rows, worst = [], 0
        for status in topic.message.get("status", []):
            if status["hardware_id"] and status["hardware_id"] != device:
                continue
            worst = max(worst, status["level"])
            label = status["name"].split(": ", 1)[-1]
            mark = {0: "OK", 1: "注意", 2: "異常", 3: "停止"}.get(status["level"], "?")
            rows.append(self._row(label, f"{mark} {status['message']}"[:40]))
        if not rows:
            return []
        panel = self._shell(topic, now, "診断", rows)
        if panel:
            panel["level"] = worst
        return [panel] if panel else []


def open_session(endpoint: str | None, listen: bool) -> "zenoh.Session":
    """ルータにつなぐ（既定）か、自分が待ち受ける（ルータが無いとき）。"""
    import json

    config = zenoh.Config()
    config.insert_json5("scouting/multicast/enabled", "false")
    if listen:
        config.insert_json5("mode", '"peer"')
        config.insert_json5("listen/endpoints", json.dumps([endpoint]))
        # スマホの clockFromRouter は、つないだ先が付ける時刻を使う
        config.insert_json5("timestamping", '{enabled: {router: true, peer: true, client: true}}')
    else:
        config.insert_json5("mode", '"client"')
        config.insert_json5("connect/endpoints", json.dumps([endpoint]))
    return zenoh.open(config)


def start(session: "zenoh.Session", collector: Collector) -> list:
    """購読はセッションを閉じるまで続く。返したものは、終わるときにundeclareする。"""
    # liveliness tokenから、ノードの名前空間が分かる（docs/protocol-notes.md 4章）。
    # historyをtrueにすると、こちらが後から入っても、すでに出ているノードの分が届く
    subscribers = [session.liveliness().declare_subscriber(
        "@ros2_lv/**", collector.on_liveliness, history=True)]
    subscribers.append(session.declare_subscriber("**", collector.on_sample))
    return subscribers
