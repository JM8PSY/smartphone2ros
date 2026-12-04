"""偽スマホ（KotlinのDesktopPhone）と、本物のルータ、本物のrclpyノードをつなぐ準備。"""
from __future__ import annotations

import os
import shutil
import socket
import subprocess
import threading
import time
from pathlib import Path

import pytest

REPO = Path(__file__).resolve().parents[2]
PORT = 7457  # 普段使いのルータ（7447）とぶつからないようにする
ENDPOINT = f"tcp/127.0.0.1:{PORT}"
DOMAIN_ID = "57"
GRADLEW = REPO / "android" / ("gradlew.bat" if os.name == "nt" else "gradlew")

os.environ.update({
    "RMW_IMPLEMENTATION": "rmw_zenoh_cpp",
    "ROS_DOMAIN_ID": DOMAIN_ID,
    "ZENOH_CONFIG_OVERRIDE": f'connect/endpoints=["{ENDPOINT}"]',
})


class Router:
    def __init__(self):
        self._process = None

    def start(self):
        from ament_index_python.packages import get_package_prefix
        suffix = ".exe" if os.name == "nt" else ""
        exe = Path(get_package_prefix("rmw_zenoh_cpp")) / "lib/rmw_zenoh_cpp" / f"rmw_zenohd{suffix}"
        self._process = subprocess.Popen(
            [str(exe)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            env={**os.environ, "ZENOH_CONFIG_OVERRIDE": f'listen/endpoints=["{ENDPOINT}"]'})
        wait_until(self._is_listening, 15, "ルータの起動")

    def stop(self):
        if self._process:
            self._process.kill()
            self._process.wait(10)

    @staticmethod
    def _is_listening() -> bool:
        with socket.socket() as s:
            s.settimeout(0.5)
            return s.connect_ex(("127.0.0.1", PORT)) == 0


class Phone:
    """java コマンドで動かす DesktopPhone。"""

    def __init__(self, classpath: str, endpoint: str = ENDPOINT):
        java = Path(os.environ["JAVA_HOME"]) / "bin/java" if "JAVA_HOME" in os.environ else "java"
        self.states: list[str] = []
        self._process = subprocess.Popen(
            [str(java), "-Dstdout.encoding=UTF-8", "-Dsun.stdout.encoding=UTF-8", "-cp", classpath,
             "phoneros2.ros.DesktopPhoneKt", endpoint, DOMAIN_ID],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, encoding="utf-8")
        threading.Thread(target=self._read_states, daemon=True).start()

    def _read_states(self):
        for line in self._process.stdout:
            self.states.append(line.strip())

    def wait_for(self, state: str, timeout: float = 15):
        wait_until(lambda: any(s.startswith(state) for s in self.states), timeout,
                   lambda: f"状態が{state}になる（{self.states}）")

    def close(self):
        """アプリの終了ボタンに相当する。tokenを取り消してから終わる。"""
        if self._process.poll() is None:
            self._process.stdin.close()
            self._process.wait(15)

    def kill(self):
        """プロセスの強制終了。tokenを取り消す暇はない。"""
        self._process.kill()
        self._process.wait(10)


def wait_until(condition, timeout: float, what):
    deadline = time.monotonic() + timeout
    while not (result := condition()):
        if time.monotonic() > deadline:
            raise AssertionError(f"時間切れ（{timeout}秒）: {what() if callable(what) else what}")
        time.sleep(0.1)
    return result


def ros2(*args: str) -> str:
    result = subprocess.run(
        [shutil.which("ros2"), *args], capture_output=True, text=True, encoding="utf-8",
        timeout=60, env={**os.environ, "PYTHONIOENCODING": "utf-8"})
    assert result.returncode == 0, result.stderr
    return result.stdout


@pytest.fixture(scope="session")
def classpath() -> str:
    subprocess.run([str(GRADLEW), "-q", ":core-ros:writeDesktopClasspath"], cwd=REPO / "android", check=True)
    return (REPO / "android/core-ros/build/desktop-classpath.txt").read_text(encoding="utf-8")


@pytest.fixture
def router():
    r = Router()
    r.start()
    yield r
    r.stop()


@pytest.fixture
def phone(router, classpath):
    p = Phone(classpath)
    p.wait_for("Connected")
    yield p
    p.kill()


@pytest.fixture
def ros_node(router):
    import rclpy
    rclpy.init()
    node = rclpy.create_node("checker", start_parameter_services=False)
    yield node
    node.destroy_node()
    rclpy.shutdown()
