#!/usr/bin/env python3
"""実機（またはエミュレータ）で、自動で確かめられる完了条件をまとめて確かめる。docs/checklists の自動の部分。

    python tools/device/acceptance.py --serial <端末番号>                  # 全部
    python tools/device/acceptance.py --serial <端末番号> rates commands   # 選んで

ROS 2の環境（RMW_IMPLEMENTATION=rmw_zenoh_cpp、ros2_wsを読み込んだもの）で実行する。ルータは別に動かしておき、
アプリはUSB（adb reverse）でつなぐ。アプリは確かめるたびに始め直す。アプリの設定のうち、ルータ（tcp/127.0.0.1:7447）、
端末名、clockFromRouter、カメラ（ON、15Hz。レートを測るときだけ30Hz）を書き換え、最後はその設定で動かしておく。
権限を確かめるときにONにしたBLEスキャン、Wi-Fiスキャン、GNSSの生データは、OFFに戻す。
人の目や耳が要ること（姿勢が端末の回転についてくる、音が聞こえる、ライトが光る）は確かめない。
autostartは端末を再起動する（画面ロックにPINなどを設定していると、解除するまで始まらないので不合格になる）。
姿勢は、置いたままの端末で、重力と磁気と、Androidの回転ベクトルに合うことを数字で確かめる（端末を動かさない）。
レートは1分だけ、画面を点けたまま測る。5分間のレートと、画面を消した10分間は、チェックリストのmeasureで確かめる。
"""
from __future__ import annotations

import argparse
import json
import random
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from phonectl import PACKAGE, Device, parse_value  # noqa: E402

NODE = "phone_sensor_node"
# 実機（Pixel 7a）で測った値をもとにした合格条件。カメラは30Hzを頼むと29.86Hzになる
RATES = ["imu/data=200±5%", "imu/data_raw=200±5%", "mag=50±5%", "pressure=10±10%", "illuminance=5±10%",
         "battery=1±10%", "camera/image_raw/compressed>=15", "camera/camera_info>=15"]
MAX_IMU_DELAY_MS = 50  # PCの時計に合わせた時刻での、imu/dataの遅延の中央値（USBで2ms、Wi-Fiでも数十ms）
CLOCK_SLACK_S = 0.005  # アプリとadbで測った端末の時計のずれの差に、2つの誤差の和の上に許す分
# 拒否してもアプリが落ちず、ほかのセンサが動くことを確かめる権限（AndroidManifest.xmlで実行時に求めるもの全部）
DENIED = ["android.permission.CAMERA", "android.permission.ACCESS_FINE_LOCATION",
          "android.permission.ACCESS_COARSE_LOCATION", "android.permission.BLUETOOTH_SCAN",
          "android.permission.POST_NOTIFICATIONS"]
PERMISSION_CHECK_OFF = {"gnssRaw": False, "ble": {"enabled": False}, "wifi": {"enabled": False}}
BOOT_TIMEOUT_S = 300  # 再起動して、ノードが現れるまでに待つ時間


class Check:
    def __init__(self, device: Device, namespace: str, base: dict, ros2: str):
        self.device, self.namespace, self.base, self._ros2 = device, namespace, base, ros2

    def ros2(self, *args: str, timeout: float = 60) -> subprocess.CompletedProcess:
        return subprocess.run([self._ros2, *args], capture_output=True, text=True, encoding="utf-8",
                              errors="replace", timeout=timeout)

    def start(self, **changes) -> None:
        settings = {"router": self.device.forward_router(), **self.base, **changes}
        self.device.start(settings)
        self.wait_for_node(True, 30)

    def node_visible(self) -> bool:
        out = self.ros2("node", "list", "--no-daemon", "--spin-time", "2").stdout
        return f"{self.namespace}/{NODE}" in out.splitlines()

    def wait_for_node(self, visible: bool, timeout: float) -> float:
        """ノードが見える（見えなくなる）までの秒数。時間切れなら例外。"""
        started = time.monotonic()
        while self.node_visible() != visible:
            if time.monotonic() - started > timeout:
                raise AssertionError(f"{timeout}秒たっても、ノードが{'見えない' if visible else '消えない'}")
        return time.monotonic() - started

    def serial(self) -> str:
        return self.device.serial or self.device.adb("get-serialno").strip()

    def measure(self, seconds: float, *expect: str, max_gap: tuple[str, ...] = (), adb: bool = False) -> dict:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "measure.json"
            args = ["run", "phone_sensor_bringup", "measure", "-n", self.namespace, "-d", str(seconds), "--json", str(path)]
            if adb:  # 端末の時計のずれを、アプリとは別にadbでも測る
                args += ["--adb", self.serial(), "--adb-path", self.device.path]
            for e in expect:
                args += ["--expect", e]
            for g in max_gap:
                args += ["--max-gap", g]
            result = self.ros2(*args, timeout=seconds + 120)
            if not path.exists():
                raise AssertionError(f"measureが動かない: {result.stderr.strip()[-500:]}")
            return json.loads(path.read_text(encoding="utf-8"))

    def publish(self, topic: str, type_name: str, value: str) -> None:
        result = self.ros2("topic", "pub", "--once", "-w", "1", f"{self.namespace}/{topic}", type_name, value)
        if result.returncode != 0:
            raise AssertionError(f"{topic}に送れない: {result.stderr.strip()[-300:]}")

    def logcat(self) -> str:
        return self.device.adb("logcat", "-d", "-s", "PhoneRos2")


def check_rates(c: Check) -> str:
    """Phase 2、3：各センサのレートと、途切れ（1分間、画面を点けたまま）。"""
    c.start(camera={**c.base["camera"], "rateHz": 30})
    result = c.measure(60, *RATES, max_gap=("imu/data=0.5",))
    assert not result["problems"], " / ".join(result["problems"])
    t = result["topics"]
    return ", ".join(f"{name} {t[name]['rate_hz']:.2f}Hz" for name in ("imu/data", "mag", "camera/image_raw/compressed"))


def check_orientation(c: Check) -> str:
    """Phase 2：imu/dataの姿勢が、加速度計（重力）と磁気センサに合い、Androidの回転ベクトルと同じ。"""
    c.start()
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder) / "attitude.json"
        result = c.ros2("run", "phone_sensor_bringup", "attitude", "-n", c.namespace, "-d", "10",
                        "--adb", c.serial(), "--adb-path", c.device.path, "--json", str(path), timeout=120)
        if not path.exists():
            raise AssertionError(f"attitudeが動かない: {(result.stderr or result.stdout).strip()[-500:]}")
        report = json.loads(path.read_text(encoding="utf-8"))
    assert not report["problems"], " / ".join(report["problems"])
    heading = (f"方位は判定しない（{report['heading_note']}）" if "heading_note" in report
               else f"磁北との差 {report['heading_deg']:+.1f}度")
    return f"重力との差 {report['tilt_deg']:.1f}度、Androidの回転ベクトルとの差 {report['android_diff']:.3f}、{heading}"


def check_clock(c: Check) -> str:
    """時刻がPCの時計に合っている。/diagnosticsのclockがrouterで、アプリの測った端末の時計のずれがadbで測ったものと合い、
    imu/dataの遅延が小さい。"""
    c.start()
    result = c.measure(20, adb=True)
    assert result.get("clock_source") == "router", f"時刻の基準が {result.get('clock_source')}"
    adb_ahead, adb_error = result.get("phone_ahead_s"), result.get("adb_error_s")
    assert adb_error is not None, "adbで時計を測れない（measureが古いなら、colcon buildし直す）"
    check, error = result.get("clock_check_s"), result.get("clock_error_s")
    assert check is not None, "アプリとadbで測った、端末の時計のずれを比べられない"
    allowed = adb_error + (error or 0) + CLOCK_SLACK_S
    assert abs(check) <= allowed, f"アプリとadbで測ったずれが{check * 1000:+.1f}ms違う（{allowed * 1000:.1f}msまで）"
    imu = result["topics"].get("imu/data", {})
    assert imu.get("delay_ms"), "imu/dataが届かない"
    assert not imu.get("backward_stamps"), f"imu/dataの時刻が{imu['backward_stamps']}回逆戻りした"
    median = imu["delay_ms"]["median"]
    assert 0 <= median < MAX_IMU_DELAY_MS, f"imu/dataの遅延の中央値が{median:.1f}ms"
    # 端末の時計がもともとPCとほぼ合っていると、アプリが時計を合わせなくても、ずれの比べ方では見分けられない
    note = "" if abs(adb_ahead) > allowed else "（端末の時計がPCとほぼ同じなので、時計を合わせていることは確かめられない）"
    return f"adbとの差 {check * 1000:+.1f}ms（{allowed * 1000:.1f}msまで）、imu/dataの遅延の中央値 {median:.1f}ms{note}"


def check_commands(c: Check) -> str:
    """Phase 5：PCからの命令が届いて、端末が動く（音と光は人が確かめる）。"""
    c.start()
    c.device.adb("logcat", "-c")
    marker = f"accept{int(time.time()) % 100000}"
    # 振動の履歴は再起動まで残るので、毎回違う長さを頼み、その長さの記録が増えたかを見る
    duration = random.randint(300, 399)

    def vibrations() -> int:
        return sum(f"opPkg: {PACKAGE}" in line and f"duration={duration}}}" in line
                   for line in c.device.shell("dumpsys", "vibrator_manager").splitlines())

    before = vibrations()
    c.publish("cmd/vibrate", "std_msgs/msg/Int32", f"{{data: {duration}}}")
    c.publish("cmd/torch", "std_msgs/msg/Bool", "{data: true}")
    c.publish("cmd/say", "std_msgs/msg/String", "{data: テスト}")
    c.publish("cmd/display", "std_msgs/msg/String", f"{{data: {marker}}}")
    time.sleep(2)
    c.publish("cmd/torch", "std_msgs/msg/Bool", "{data: false}")
    log = c.logcat()
    for expected in (f"命令: vibrate {duration}", "命令: torch true", "命令: say テスト", "命令: torch false"):
        assert expected in log, f"「{expected}」が記録にない"
    assert "ライトを使えない" not in log and "読み上げられない" not in log, "ライトか読み上げが失敗した"
    # durationMsは実際に震えた長さ（323msなど）なので、頼んだ長さ（effectのduration）で探す
    assert vibrations() > before, f"振動の履歴に、アプリの{duration}msが増えていない"
    c.device.shell("input", "keyevent", "KEYCODE_WAKEUP")
    c.device.shell("wm", "dismiss-keyguard")
    time.sleep(1)
    c.device.shell("uiautomator", "dump", "/sdcard/acceptance_ui.xml")
    screen = c.device.shell("cat", "/sdcard/acceptance_ui.xml")
    assert marker in screen, f"画面に「{marker}」が出ていない"
    return "振動、ライト、読み上げ、表示"


def check_liveliness(c: Check) -> str:
    """Phase 1：止めるとノードが消え、始めると現れる。アプリが強制終了されても消える。"""
    c.start()
    c.device.stop()
    gone = c.wait_for_node(False, 15)
    c.device.start({"router": c.device.forward_router(), **c.base})
    back = c.wait_for_node(True, 30)
    c.device.shell("am", "force-stop", PACKAGE)
    killed = c.wait_for_node(False, 15)
    c.start()
    return f"止めて{gone:.1f}秒で消え、始めて{back:.1f}秒で現れ、強制終了して{killed:.1f}秒で消えた"


def check_autostart(c: Check) -> str:
    """autoStart：端末を再起動すると、アプリを開かずに送信が始まる。端末を再起動する。"""
    try:
        c.start(autoStart=True)  # 設定を保存させてから、いったん止める（止まっていても、起動時に始まることを見る）
        c.device.stop()
        c.wait_for_node(False, 15)
        c.device.adb("reboot")
        c.device.adb("wait-for-device", timeout=BOOT_TIMEOUT_S)
        deadline = time.monotonic() + BOOT_TIMEOUT_S
        while c.device.shell("getprop", "sys.boot_completed").strip() != "1":
            assert time.monotonic() < deadline, f"{BOOT_TIMEOUT_S}秒たっても起動が終わらない"
            time.sleep(2)
        c.device.shell("wm", "dismiss-keyguard")  # PINなどを設定していなければ、これで解除できる
        c.device.forward_router()  # 再起動でadb reverseが消えるので、つなぎ直す（アプリは2秒ごとに試している）
        back = c.wait_for_node(True, BOOT_TIMEOUT_S)
        log = c.logcat()
        assert "自動で始める" in log, "BootReceiverが動いた記録がない（画面ロックを解除するまで始まらない端末かもしれない）"
        return f"再起動して、アプリを開かずに{back:.0f}秒で現れた"
    finally:
        try:  # 設定は保存されるので、OFFに戻す
            c.start(autoStart=False)
        except Exception as e:
            print(f"autoStartをOFFに戻せない: {e}", file=sys.stderr)


def check_permissions(c: Check) -> str:
    """CLAUDE.md 6：権限を拒否しても落ちず、ほかのセンサは動く。権限の要るGNSS、BLE、Wi-FiスキャンもONにする。"""
    try:
        for p in DENIED:
            c.device.shell("pm", "revoke", PACKAGE, p)
        c.device.adb("logcat", "-b", "all", "-c")
        c.start(gnss={"enabled": True}, gnssRaw=True, ble={"enabled": True}, wifi={"enabled": True})  # カメラはbaseでON
        time.sleep(5)
        assert c.device.shell("pidof", PACKAGE).strip(), "アプリが落ちた"
        result = c.measure(15)
        t = result["topics"]
        assert t.get("imu/data", {}).get("count", 0) > 1000, "権限の要らないimu/dataが届かない"
        assert not t.get("camera/image_raw/compressed", {}).get("count"), "権限がないのに画像が届いた"
        crashes = c.device.adb("logcat", "-d", "-b", "crash")
        assert PACKAGE not in crashes, f"例外で落ちた: {crashes[-500:]}"
        return "カメラ、位置情報、BLE、通知なしで、IMUは動いた"
    finally:
        for p in DENIED:  # 1つ戻せなくても、残りは戻す
            try:
                c.device.shell("pm", "grant", PACKAGE, p)
            except Exception as e:
                print(f"権限を戻せない（手で許可する）: {p}: {e}", file=sys.stderr)
        try:  # 設定は保存されるので、ONにしたものを戻す
            c.device.start({"router": c.device.forward_router(), **c.base, **PERMISSION_CHECK_OFF})
        except Exception as e:
            print(f"BLE、Wi-Fiスキャン、GNSSの生データをOFFに戻せない: {e}", file=sys.stderr)


CHECKS = {
    "rates": check_rates,
    "orientation": check_orientation,
    "clock": check_clock,
    "commands": check_commands,
    "liveliness": check_liveliness,
    "permissions": check_permissions,
    "autostart": check_autostart,  # 端末を再起動するので、最後に置く
}


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial")
    parser.add_argument("--device-name", default="pixel7a", help="アプリの端末名。名前空間は /phone/<端末名>")
    parser.add_argument("--set", action="append", default=[], metavar="KEY=VALUE", help="毎回の設定に足すもの")
    parser.add_argument("checks", nargs="*", help=f"{', '.join(CHECKS)} から選ぶ。省くと全部")
    args = parser.parse_args()
    if unknown := [name for name in args.checks if name not in CHECKS]:
        parser.error(f"知らない確認: {', '.join(unknown)}")

    ros2 = shutil.which("ros2")
    if not ros2:
        sys.exit("ros2が見つからない。ROS 2の環境で実行する")
    base = {"deviceName": args.device_name, "clockFromRouter": True, "camera": {"enabled": True, "rateHz": 15}}
    base.update((k, parse_value(v)) for k, v in (item.split("=", 1) for item in args.set))
    check = Check(Device(args.serial), f"/phone/{args.device_name}", base, ros2)

    failed = []
    for name in args.checks or list(CHECKS):
        started = time.monotonic()
        try:
            detail = CHECKS[name](check)
            print(f"合格   {name}: {detail}（{time.monotonic() - started:.0f}秒）", flush=True)
        except Exception as e:  # 1つ失敗しても、残りは確かめる
            failed.append(name)
            print(f"不合格 {name}: {e}", flush=True)
    try:
        check.start()  # 最後は普段の設定で動かしておく
    except Exception as e:
        print(f"最後にアプリを始め直せない: {e}")
    print("不合格: " + ", ".join(failed) if failed else "合格")
    sys.exit(bool(failed))


if __name__ == "__main__":
    main()
