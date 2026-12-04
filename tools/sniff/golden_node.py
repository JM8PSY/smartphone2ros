#!/usr/bin/env python3
"""goldenキャプチャ用の、固定値を出し続ける本物のROS 2ノード。

ノード名、名前空間、トピック、QoSは、スマホが出す予定のもの（docs/PLAN.md の3章）に合わせてある。
フィールドの取り違えに気づけるよう、値はすべて別々にしてある。
"""
import rclpy
from builtin_interfaces.msg import Time
from geometry_msgs.msg import Quaternion, Transform, TransformStamped, Vector3
from rclpy.executors import ExternalShutdownException
from rclpy.node import Node
from rclpy.parameter import Parameter
from rclpy.qos import DurabilityPolicy, QoSProfile, qos_profile_sensor_data
from sensor_msgs.msg import CompressedImage, Imu, NavSatFix, NavSatStatus
from std_msgs.msg import Header, String
from tf2_msgs.msg import TFMessage

STAMP = Time(sec=1700000000, nanosec=123456789)


def header(frame_id: str) -> Header:
    return Header(stamp=STAMP, frame_id=frame_id)


def covariance(base: float) -> list[float]:
    return [base + i / 8 for i in range(9)]


DEFAULT_QOS = QoSProfile(depth=10)
STATIC_TF_QOS = QoSProfile(depth=1, durability=DurabilityPolicy.TRANSIENT_LOCAL)

MESSAGES = [
    ("chatter", DEFAULT_QOS, String(data="こんにちは pixel7a")),
    ("golden/header", DEFAULT_QOS, header("pixel7a_imu_link")),
    ("imu/data", qos_profile_sensor_data, Imu(
        header=header("pixel7a_imu_link"),
        orientation=Quaternion(x=0.1, y=-0.2, z=0.3, w=0.9),
        orientation_covariance=covariance(1.0),
        angular_velocity=Vector3(x=0.01, y=-0.02, z=0.03),
        angular_velocity_covariance=covariance(10.0),
        linear_acceleration=Vector3(x=0.5, y=-0.25, z=9.80665),
        linear_acceleration_covariance=covariance(100.0))),
    ("gnss/fix", qos_profile_sensor_data, NavSatFix(
        header=header("pixel7a_gnss_link"),
        status=NavSatStatus(
            status=NavSatStatus.STATUS_SBAS_FIX,
            service=NavSatStatus.SERVICE_GPS | NavSatStatus.SERVICE_GALILEO),
        latitude=35.681236, longitude=139.767125, altitude=42.5,
        position_covariance=covariance(2.0),
        position_covariance_type=NavSatFix.COVARIANCE_TYPE_DIAGONAL_KNOWN)),
    ("camera/image_raw/compressed", qos_profile_sensor_data, CompressedImage(
        header=header("pixel7a_camera_link"), format="jpeg",
        data=bytes.fromhex("ffd8ffe000104a46494600ffd9"))),
    ("/tf_static", STATIC_TF_QOS, TFMessage(transforms=[
        TransformStamped(
            header=header("pixel7a_base_link"), child_frame_id="pixel7a_imu_link",
            transform=Transform(
                translation=Vector3(x=0.01, y=0.02, z=0.03),
                rotation=Quaternion(x=0.0, y=0.0, z=0.0, w=1.0))),
        TransformStamped(
            header=header("pixel7a_imu_link"), child_frame_id="pixel7a_camera_link",
            transform=Transform(
                translation=Vector3(x=-0.04, y=0.05, z=-0.06),
                rotation=Quaternion(x=0.5, y=-0.5, z=0.5, w=-0.5))),
    ])),
]


class GoldenNode(Node):
    def __init__(self):
        # サービスはスマホも出さないので止める。RoboStackのWindows版rclpyは、48文字以上の
        # トピック名・サービス名でクラッシュするため、止めないと起動もできない
        # （/phone/pixel7a/phone_sensor_node/get_type_description など）
        super().__init__(
            "phone_sensor_node", namespace="/phone/pixel7a",
            start_parameter_services=False,
            parameter_overrides=[Parameter("start_type_description_service", value=False)])
        self._pubs = [(self.create_publisher(type(m), t, q), m) for t, q, m in MESSAGES]
        self.create_timer(0.5, self._publish_all)

    def _publish_all(self):
        for pub, message in self._pubs:
            pub.publish(message)


def main():
    rclpy.init()
    try:
        rclpy.spin(GoldenNode())
    except (KeyboardInterrupt, ExternalShutdownException):
        pass


if __name__ == "__main__":
    main()
