"""KotlinのノードがPCの本物のROS 2から「普通のノード」に見えることを確かめる。

    pixi run python -m pytest tools/interop    （JAVA_HOMEが要る）
"""
import time

import rclpy
from conftest import Phone, Router, ros2, wait_until
from rclpy.qos import DurabilityPolicy, QoSProfile, qos_profile_sensor_data
from sensor_msgs.msg import Imu
from std_msgs.msg import String
from tf2_msgs.msg import TFMessage

NODE = "/phone/desktop/phone_sensor_node"


def receive(node, msg_type, topic, qos, count=1, timeout=10.0):
    received = []
    subscription = node.create_subscription(msg_type, topic, lambda m: received.append((time.time(), m)), qos)
    deadline = time.monotonic() + timeout
    while len(received) < count and time.monotonic() < deadline:
        rclpy.spin_once(node, timeout_sec=0.1)
    node.destroy_subscription(subscription)
    assert len(received) >= count, f"{topic}: {timeout}秒で{len(received)}件しか届かなかった"
    return received


def node_names(node):
    rclpy.spin_once(node, timeout_sec=0)
    return [f"{ns.rstrip('/')}/{name}" for name, ns in node.get_node_names_and_namespaces()]


def test_ros2_cli_sees_an_ordinary_node(phone):
    assert NODE in ros2("node", "list", "--no-daemon", "--spin-time", "3").splitlines()
    topics = ros2("topic", "list", "-t", "--no-daemon", "--spin-time", "3").splitlines()
    assert "/phone/desktop/chatter [std_msgs/msg/String]" in topics
    assert "/phone/desktop/imu/data [sensor_msgs/msg/Imu]" in topics
    assert "/tf_static [tf2_msgs/msg/TFMessage]" in topics


def test_messages_arrive_with_their_values(phone, ros_node):
    _, message = receive(ros_node, String, "/phone/desktop/chatter", 10)[0]
    assert message.data.startswith("こんにちは ")
    _, imu = receive(ros_node, Imu, "/phone/desktop/imu/data", qos_profile_sensor_data)[0]
    assert (imu.header.frame_id, imu.linear_acceleration.z) == ("desktop_imu_link", 9.8)
    assert list(imu.orientation_covariance) == [float(i) for i in range(9)]


def test_imu_keeps_200hz(phone, ros_node):
    received = receive(ros_node, Imu, "/phone/desktop/imu/data", qos_profile_sensor_data, count=600)
    rate = 599 / (received[-1][0] - received[0][0])
    assert 190 < rate < 210


def test_late_subscriber_still_gets_the_static_transform(phone, ros_node):
    qos = QoSProfile(depth=1, durability=DurabilityPolicy.TRANSIENT_LOCAL)
    _, message = receive(ros_node, TFMessage, "/tf_static", qos)[0]
    assert message.transforms[0].child_frame_id == "desktop_imu_link"


def test_phone_receives_what_ros2_publishes(phone, ros_node):
    # ros2 topic pub --once は、購読している相手が見つかるまで待ってから送る
    ros2("topic", "pub", "--once", "/phone/desktop/cmd/say", "std_msgs/msg/String", "{data: こんにちは}")
    phone.wait_for("say こんにちは", 5)
    publisher = ros_node.create_publisher(String, "/phone/desktop/cmd/say", 10)
    wait_until(lambda: publisher.get_subscription_count() == 1, 10, "購読が見える")
    publisher.publish(String(data="2通目"))
    phone.wait_for("say 2通目", 5)


def test_node_disappears_when_the_app_is_closed(phone, ros_node):
    wait_until(lambda: NODE in node_names(ros_node), 10, "ノードが見える")
    phone.close()
    wait_until(lambda: NODE not in node_names(ros_node), 5, "ノードが消える")


def test_node_disappears_when_the_app_is_killed(phone, ros_node):
    wait_until(lambda: NODE in node_names(ros_node), 10, "ノードが見える")
    phone.kill()
    wait_until(lambda: NODE not in node_names(ros_node), 15, "ノードが消える")


def test_phone_comes_back_after_the_router_restarts(phone, router):
    router.stop()
    time.sleep(3)
    router.start()

    def visible():
        return NODE in ros2("node", "list", "--no-daemon", "--spin-time", "2").splitlines()
    wait_until(visible, 30, "ルータの再起動後にノードが戻る")


def test_phone_waits_for_a_router_that_starts_later(classpath):
    phone, router = Phone(classpath), Router()
    try:
        phone.wait_for("Retrying")
        router.start()
        phone.wait_for("Connected", 10)
    finally:
        phone.kill()
        router.stop()


def test_unreachable_address_fails_soon_and_the_app_can_still_be_closed(classpath):
    phone = Phone(classpath, "tcp/10.255.255.1:7447")  # 応答がまったくない宛先
    try:
        phone.wait_for("Retrying", 15)
        started = time.monotonic()
        phone.close()
        assert time.monotonic() - started < 12
    finally:
        phone.kill()


def test_measures_the_router_clock(phone):
    """ルータが付けた時刻から、ルータ（このPC）の時計を測れる。同じPCなので、差はほぼ0になる。"""
    phone.wait_for("clock ")
    wait_until(lambda: sum(s.startswith("clock ") for s in phone.states) >= 3, 10, "3回測る")
    for line in [s for s in phone.states if s.startswith("clock ")]:
        difference_ms, round_trip_ms = map(float, line.split()[1:])
        print(line)
        # System.currentTimeMillisはミリ秒単位なので、そのぶんの誤差を許す
        assert abs(difference_ms) < 5, line
        assert 0 <= round_trip_ms < 50, line


def test_keeps_measuring_the_router_clock_after_a_quick_router_restart(phone, router):
    """rmw_zenohdは起動するたびにZIDが変わる。10秒以内に起動し直すと、セッションはそのまま新しいルータにつなぎ直すので、
    最初のルータのZIDを覚えて比べていると、それ以後の時刻をすべて捨ててしまう。"""
    wait_until(lambda: sum(s.startswith("clock ") for s in phone.states) >= 1, 10, "1回測る")
    router.stop()
    router.start()
    restarted = len(phone.states)
    wait_until(lambda: sum(s.startswith("clock ") for s in phone.states[restarted:]) >= 3, 20,
               lambda: f"再起動の後に3回測る（{phone.states[restarted:]}）")
    print("再起動の後:", [s for s in phone.states[restarted:] if not s.startswith("clock ")])
