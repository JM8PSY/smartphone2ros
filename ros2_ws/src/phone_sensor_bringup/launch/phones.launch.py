"""スマホを1台以上まとめて表示する。

    ros2 launch phone_sensor_bringup phones.launch.py devices:=pixel7a
    ros2 launch phone_sensor_bringup phones.launch.py devices:=pixel7a,pixel8 router:=false

端末ごとに、姿勢（TF）とカメラ画像を出す。アプリの端末名をdevicesに並べる。
"""
import tempfile
from pathlib import Path

from ament_index_python.packages import get_package_share_directory
from launch import LaunchDescription
from launch.actions import DeclareLaunchArgument, IncludeLaunchDescription, OpaqueFunction
from launch.conditions import IfCondition
from launch.launch_description_sources import PythonLaunchDescriptionSource
from launch.substitutions import LaunchConfiguration
from launch_ros.actions import Node

from phone_sensor_bringup.rviz_config import render

SHARE = Path(get_package_share_directory("phone_sensor_bringup"))


def start_views(context):
    config = context.launch_configurations
    devices = [d.strip() for d in config["devices"].split(",") if d.strip()]
    rviz_file = Path(tempfile.mkdtemp(prefix="phone_rviz_")) / "phones.rviz"
    rviz_file.write_text(
        render(SHARE / "rviz/phones.rviz", devices, config["namespace_prefix"]), encoding="utf-8")
    return [
        # parameters=で渡すとparams-fileになり、Windows版のrclpyが落ちる（docs/protocol-notes.md 9章）
        Node(package="phone_sensor_bringup", executable="orientation_tf", output="screen", ros_arguments=[
            "-p", f"devices:=[{','.join(devices)}]", "-p", f"namespace_prefix:={config['namespace_prefix']}"]),
        Node(package="rviz2", executable="rviz2", arguments=["-d", str(rviz_file)],
             condition=IfCondition(LaunchConfiguration("rviz"))),
    ]


def generate_launch_description():
    return LaunchDescription([
        DeclareLaunchArgument("devices", default_value="pixel7a", description="アプリの端末名。カンマで区切る"),
        DeclareLaunchArgument("namespace_prefix", default_value="/phone"),
        DeclareLaunchArgument("router", default_value="true", description="Zenohルータも起動する"),
        DeclareLaunchArgument("rviz", default_value="true"),
        IncludeLaunchDescription(
            PythonLaunchDescriptionSource(str(SHARE / "launch/router.launch.py")),
            condition=IfCondition(LaunchConfiguration("router"))),
        OpaqueFunction(function=start_views),
    ])
