"""スマホがつなぎに来るZenohルータ。

    ros2 launch phone_sensor_bringup router.launch.py
    ros2 launch phone_sensor_bringup router.launch.py listen:=tcp/100.64.0.1:7447   # Tailscaleの中からだけ受ける

このPCのROSノードからの接続は、いつも受ける。
rmw_zenohの既定の設定を使い、待ち受けだけを変える。認証も暗号化もないので、信頼できるネットワークで使うこと。
"""
import json
import os

from launch import LaunchDescription
from launch.actions import DeclareLaunchArgument, OpaqueFunction
from launch_ros.actions import Node

from phone_sensor_bringup.router_config import listen_endpoints

# Linuxの[::]はIPv4も受けるが、WindowsではIPv6だけになる
DEFAULT_LISTEN = "tcp/[::]:7447,tcp/0.0.0.0:7447" if os.name == "nt" else "tcp/[::]:7447"


def start_router(context):
    endpoints = listen_endpoints(context.launch_configurations["listen"])
    return [Node(
        package="rmw_zenoh_cpp", executable="rmw_zenohd", output="screen",
        additional_env={"ZENOH_CONFIG_OVERRIDE": f"listen/endpoints={json.dumps(endpoints)}"})]


def generate_launch_description():
    return LaunchDescription([
        DeclareLaunchArgument("listen", default_value=DEFAULT_LISTEN, description="待ち受けるアドレス。カンマで区切る"),
        OpaqueFunction(function=start_router),
    ])
