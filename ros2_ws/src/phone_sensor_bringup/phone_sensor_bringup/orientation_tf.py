#!/usr/bin/env python3
"""rvizで姿勢を見るためのノード。imu/dataの姿勢を、world → <端末名>_base_link のTFにして出す。

位置は分からないので、端末を横に並べて置く。表示用なので、robot_localizationなど、
自分でbase_linkのTFを出すものと一緒に使わないこと。
"""
from __future__ import annotations

import rclpy
from geometry_msgs.msg import Quaternion, TransformStamped
from rclpy.executors import ExternalShutdownException
from rclpy.node import Node
from rclpy.qos import DurabilityPolicy, QoSProfile, qos_profile_sensor_data
from sensor_msgs.msg import Imu
from tf2_msgs.msg import TFMessage

IDENTITY = (0.0, 0.0, 0.0, 1.0)


def multiply(a: tuple, b: tuple) -> tuple:
    """回転の合成。bを先に行う。並びはx、y、z、w。"""
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return (aw * bx + ax * bw + ay * bz - az * by,
            aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw,
            aw * bw - ax * bx - ay * by - az * bz)


def base_orientation(world_to_imu: tuple, base_to_imu: tuple) -> tuple:
    """世界から見た端末の向きと、取り付けの向きから、base_linkの向きを求める。"""
    x, y, z, w = base_to_imu
    return multiply(world_to_imu, (-x, -y, -z, w))


def to_tuple(q: Quaternion) -> tuple:
    return q.x, q.y, q.z, q.w


class OrientationTf(Node):
    def __init__(self):
        super().__init__("orientation_tf")
        devices = self.declare_parameter("devices", ["pixel7a"]).value
        prefix = self.declare_parameter("namespace_prefix", "/phone").value
        spacing = self.declare_parameter("spacing", 0.5).value
        self._mounting: dict[str, tuple] = {}
        self._tf = self.create_publisher(TFMessage, "/tf", 100)
        self.create_subscription(
            TFMessage, "/tf_static", self._on_static, QoSProfile(depth=100, durability=DurabilityPolicy.TRANSIENT_LOCAL))
        for i, device in enumerate(devices):
            self.create_subscription(
                Imu, f"{prefix}/{device}/imu/data",
                lambda m, d=device, y=-i * spacing: self._on_imu(m, d, y), qos_profile_sensor_data)

    def _on_static(self, message: TFMessage) -> None:
        for t in message.transforms:
            self._mounting[t.child_frame_id] = to_tuple(t.transform.rotation)

    def _on_imu(self, message: Imu, device: str, y: float) -> None:
        mounting = self._mounting.get(message.header.frame_id, IDENTITY)
        transform = TransformStamped()
        transform.header.stamp = message.header.stamp
        transform.header.frame_id = "world"
        transform.child_frame_id = f"{device}_base_link"
        transform.transform.translation.y = y
        r = transform.transform.rotation
        r.x, r.y, r.z, r.w = base_orientation(to_tuple(message.orientation), mounting)
        self._tf.publish(TFMessage(transforms=[transform]))


def main() -> None:
    rclpy.init()
    try:
        rclpy.spin(OrientationTf())
    except (KeyboardInterrupt, ExternalShutdownException):
        pass


if __name__ == "__main__":
    main()
