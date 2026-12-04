#!/usr/bin/env python3
"""goldenキャプチャ用の、固定値を出し続ける本物のROS 2ノード。

ノード名、名前空間、トピック、QoSは、スマホが出す予定のもの（docs/PLAN.md の3章）に合わせてある。
フィールドの取り違えに気づけるよう、値はすべて別々にしてある。
"""
import rclpy
from builtin_interfaces.msg import Time
from diagnostic_msgs.msg import DiagnosticArray, DiagnosticStatus, KeyValue
from geometry_msgs.msg import (
    Point, Pose, PoseStamped, PoseWithCovariance, Quaternion, Transform, TransformStamped, Twist,
    TwistWithCovariance, TwistWithCovarianceStamped, Vector3)
from nav_msgs.msg import Odometry
from phone_sensor_msgs.msg import BleDevice, BleScan, GnssMeasurement, GnssRaw, WifiAccessPoint, WifiScan
from rclpy.executors import ExternalShutdownException
from rclpy.node import Node
from rclpy.parameter import Parameter
from rclpy.qos import DurabilityPolicy, QoSProfile, qos_profile_sensor_data
from sensor_msgs.msg import (
    BatteryState, CameraInfo, CompressedImage, FluidPressure, Illuminance, Image, Imu, MagneticField, NavSatFix,
    NavSatStatus, RegionOfInterest)
from std_msgs.msg import Bool, Header, Int32, MultiArrayDimension, MultiArrayLayout, String, UInt8MultiArray
from tf2_msgs.msg import TFMessage

STAMP = Time(sec=1700000000, nanosec=123456789)


def header(frame_id: str) -> Header:
    return Header(stamp=STAMP, frame_id=frame_id)


def covariance(base: float, size: int = 9) -> list[float]:
    return [base + i / 8 for i in range(size)]


POSE = Pose(position=Point(x=1.5, y=-2.5, z=3.5), orientation=Quaternion(x=0.1, y=-0.2, z=0.3, w=0.9))
TWIST = Twist(linear=Vector3(x=0.1, y=0.2, z=0.3), angular=Vector3(x=0.4, y=0.5, z=0.6))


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
    ("mag", qos_profile_sensor_data, MagneticField(
        header=header("pixel7a_imu_link"), magnetic_field=Vector3(x=2.1e-5, y=-3.2e-5, z=4.3e-5),
        magnetic_field_covariance=covariance(3.0))),
    ("pressure", qos_profile_sensor_data, FluidPressure(
        header=header("pixel7a_imu_link"), fluid_pressure=101325.25, variance=4.0)),
    ("illuminance", qos_profile_sensor_data, Illuminance(
        header=header("pixel7a_light_link"), illuminance=321.5, variance=9.0)),
    ("gnss/vel", qos_profile_sensor_data, TwistWithCovarianceStamped(
        header=header("pixel7a_gnss_link"),
        twist=TwistWithCovariance(twist=TWIST, covariance=covariance(5.0, 36)))),
    ("camera/camera_info", qos_profile_sensor_data, CameraInfo(
        header=header("pixel7a_camera_link"), height=720, width=1280, distortion_model="plumb_bob",
        d=covariance(0.5, 5), k=covariance(600.0), r=covariance(1.0), p=covariance(700.0, 12),
        binning_x=2, binning_y=3,
        roi=RegionOfInterest(x_offset=4, y_offset=5, height=6, width=7, do_rectify=True))),
    # 測れない値はNaNにする決まり。スマホも同じように出す
    ("battery", DEFAULT_QOS, BatteryState(
        header=header("pixel7a_base_link"), voltage=4.125, temperature=31.5, current=-0.25, charge=float("nan"),
        capacity=float("nan"), design_capacity=4.385, percentage=0.75,
        power_supply_status=BatteryState.POWER_SUPPLY_STATUS_DISCHARGING,
        power_supply_health=BatteryState.POWER_SUPPLY_HEALTH_GOOD,
        power_supply_technology=BatteryState.POWER_SUPPLY_TECHNOLOGY_LION, present=True,
        cell_voltage=[4.125, float("nan")], cell_temperature=[31.5], location="phone", serial_number="abc")),
    ("/diagnostics", DEFAULT_QOS, DiagnosticArray(header=header(""), status=[
        DiagnosticStatus(
            level=DiagnosticStatus.WARN, name="pixel7a: thermal", message="hot", hardware_id="pixel7a",
            values=[KeyValue(key="status", value="moderate"), KeyValue(key="battery_c", value="41.5")]),
        DiagnosticStatus(level=DiagnosticStatus.OK, name="pixel7a: imu/data", message="ok", hardware_id="pixel7a"),
    ])),
    ("cmd/torch", DEFAULT_QOS, Bool(data=True)),
    ("cmd/vibrate", DEFAULT_QOS, Int32(data=-1234567)),
    ("serial/rx", DEFAULT_QOS, UInt8MultiArray(
        layout=MultiArrayLayout(dim=[MultiArrayDimension(label="bytes", size=3, stride=3)], data_offset=1),
        data=[0, 127, 255])),
    ("arcore/pose", qos_profile_sensor_data, PoseStamped(header=header("pixel7a_arcore_odom"), pose=POSE)),
    ("arcore/odom", qos_profile_sensor_data, Odometry(
        header=header("pixel7a_arcore_odom"), child_frame_id="pixel7a_arcore_link",
        pose=PoseWithCovariance(pose=POSE, covariance=covariance(6.0, 36)),
        twist=TwistWithCovariance(twist=TWIST, covariance=covariance(7.0, 36)))),
    ("arcore/depth", qos_profile_sensor_data, Image(
        header=header("pixel7a_arcore_camera_link"), height=2, width=3, encoding="16UC1", is_bigendian=0, step=6,
        data=bytes(range(12)))),
    ("ble/scan", DEFAULT_QOS, BleScan(header=header("pixel7a_base_link"), devices=[
        BleDevice(last_seen=STAMP, address="12:34:56:78:9A:BC", name="ビーコン", rssi=-67, tx_power=-12,
                  advertisement=bytes.fromhex("0201061aff4c00")),
        BleDevice(last_seen=Time(sec=1700000001, nanosec=5), address="AA:BB:CC:DD:EE:FF", name="", rssi=-101,
                  tx_power=BleDevice.TX_POWER_UNKNOWN),
    ])),
    ("wifi/scan", DEFAULT_QOS, WifiScan(header=header("pixel7a_base_link"), access_points=[
        WifiAccessPoint(last_seen=STAMP, ssid="研究室", bssid="12:34:56:78:9a:bc", rssi=-55, frequency=5180),
        WifiAccessPoint(last_seen=STAMP, ssid="", bssid="aa:bb:cc:dd:ee:ff", rssi=-90, frequency=2412),
    ])),
    ("gnss/raw", qos_profile_sensor_data, GnssRaw(
        header=header("pixel7a_gnss_link"), time_ns=1234567890123, full_bias_ns=-1300000000123456789, bias_ns=0.25,
        drift_nsps=-3.5, hardware_clock_discontinuity_count=7, measurements=[
            GnssMeasurement(
                constellation=1, svid=12, state=16399, received_sv_time_ns=345678901234567,
                received_sv_time_uncertainty_ns=15, time_offset_ns=0.5, cn0_dbhz=38.5, pseudorange_rate_mps=-123.25,
                pseudorange_rate_uncertainty_mps=0.125, accumulated_delta_range_state=1,
                accumulated_delta_range_m=456.75, accumulated_delta_range_uncertainty_m=0.0625,
                carrier_frequency_hz=1575420030.0, multipath_indicator=2),
            GnssMeasurement(constellation=6, svid=3, carrier_frequency_hz=float("nan")),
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
