"""名前空間の下の全トピックを購読して、届き方を記録する。"""
from __future__ import annotations

import struct
import time

import rclpy
from rclpy.node import Node
from rclpy.qos import QoSProfile, qos_profile_sensor_data
from rosidl_runtime_py.utilities import get_message

from phone_sensor_bringup.stats import TopicLog


def stamp_of(payload: bytes) -> float:
    """先頭がstd_msgs/Headerの型の、CDRの先頭にある時刻。全体を読むより速い。"""
    sec, nanosec = struct.unpack_from("<iI", payload, 4)
    return sec + nanosec * 1e-9


def starts_with_header(message_type) -> bool:
    return next(iter(message_type.get_fields_and_field_types().values()), None) == "std_msgs/Header"


class Recorder:
    def __init__(self, node: Node, namespace: str):
        self._node = node
        self._prefix = namespace.rstrip("/") + "/"
        self._logs: dict[str, TopicLog] = {}

    def subscribe_all(self, settle: float) -> None:
        """settle秒だけ待って、見つかったトピックを購読する。"""
        self.spin(settle)
        for topic, types in self._node.get_topic_names_and_types():
            if topic.startswith(self._prefix) and self._node.count_publishers(topic):
                self._subscribe(topic, types[0])
        self.spin(1.0)

    def take(self) -> dict[str, TopicLog]:
        """これまでの記録を返して、新しく記録し始める。"""
        taken = self._logs
        self._logs = {name: TopicLog() for name in taken}
        return taken

    def spin(self, seconds: float) -> None:
        deadline = time.monotonic() + seconds
        while (left := deadline - time.monotonic()) > 0:
            rclpy.spin_once(self._node, timeout_sec=left)

    def _subscribe(self, topic: str, type_name: str) -> None:
        message_type = get_message(type_name)
        has_stamp = starts_with_header(message_type)
        name = topic.removeprefix(self._prefix)
        self._logs[name] = TopicLog()

        def on_message(payload: bytes) -> None:
            self._logs[name].add(time.time(), stamp_of(payload) if has_stamp else None, len(payload))

        publishers = self._node.get_publishers_info_by_topic(topic)
        reliable = all(p.qos_profile.reliability.name == "RELIABLE" for p in publishers)
        qos = QoSProfile(depth=100) if reliable else qos_profile_sensor_data
        self._node.create_subscription(message_type, topic, on_message, qos, raw=True)
