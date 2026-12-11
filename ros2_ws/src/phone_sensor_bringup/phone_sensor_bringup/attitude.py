"""imu/dataの姿勢が、加速度計と磁気センサに合っているかを数字で確かめる（rvizで見る代わりの一部）。

    ros2 run phone_sensor_bringup attitude -n /phone/pixel7a -d 10 [--adb <端末番号>]

端末を置いたまま（動かさずに）実行する。姿勢で端末の座標から世界（東がx、北がy、上がz）へ回すと、
- 加速度計の値（止まっていれば重力の反力で、上向き）は、真上を向くはず
- 磁気センサの値は、水平の向きが北（y）を向くはず（磁北。姿勢も磁北を基準にしている）
四元数の向きの取り違え（共役）や、軸の取り違えがあると、どちらかが大きくずれる。
端末が平らで、たまたま北を向いているときは、共役は見分けられない。少し傾けて置くと確実になる。

磁気が地磁気（25〜65µT）の強さでないとき（PCや金属の近く）や、端末が方位の精度を悪く見積もっているとき
（imu/dataの方位の分散が大きい）は、方位は判定しない。--adbを付けると、Androidが出す回転ベクトル
（dumpsys sensorservice）と、imu/dataの姿勢が同じかも確かめる。こちらは磁気の乱れによらない。
"""
from __future__ import annotations

import argparse
import bisect
import json
import math
import shutil
import re
import statistics
import subprocess
import sys

MAX_TILT_DEG = 5.0      # 姿勢から見た重力と、加速度計の向きの差
MAX_HEADING_DEG = 15.0  # 姿勢から見た磁北と、磁気センサの向きの差（屋内の磁気の乱れで、少しはずれる）
EARTH_FIELD_UT = (25.0, 65.0)  # 地磁気の強さ。この外なら、磁気が乱れている
MAX_ANDROID_DIFF = 0.03  # imu/dataの姿勢と、dumpsysの回転ベクトル（小数2桁）の、成分ごとの差

Vector = tuple[float, float, float]
Quaternion = tuple[float, float, float, float]  # (x, y, z, w)。端末の座標から世界への回転


def rotate(q: Quaternion, v: Vector) -> Vector:
    """ベクトルvを四元数qで回す。"""
    x, y, z, w = q
    # v + 2w(u×v) + 2u×(u×v)、u = (x, y, z)
    cx, cy, cz = y * v[2] - z * v[1], z * v[0] - x * v[2], x * v[1] - y * v[0]
    return (v[0] + 2 * (w * cx + y * cz - z * cy),
            v[1] + 2 * (w * cy + z * cx - x * cz),
            v[2] + 2 * (w * cz + x * cy - y * cx))


def tilt_error_deg(q: Quaternion, accel: Vector) -> float:
    """加速度計の値を世界へ回したものと、真上との角度。"""
    world = rotate(q, accel)
    norm = math.sqrt(sum(c * c for c in world))
    return math.degrees(math.acos(max(-1.0, min(1.0, world[2] / norm)))) if norm else float("nan")


def heading_error_deg(q: Quaternion, field: Vector) -> float:
    """磁気センサの値を世界へ回したものの水平の向き。北から東へ正。"""
    world = rotate(q, field)
    return math.degrees(math.atan2(world[0], world[1]))


def up_axis(q: Quaternion) -> float:
    """端末のz（画面の向き）を世界へ回したものの上向きの成分。1なら画面が真上。"""
    return rotate(q, (0.0, 0.0, 1.0))[2]


def norm(v) -> float:
    return math.sqrt(sum(c * c for c in v))


def rotation_difference(a: Quaternion, b: Quaternion) -> float:
    """2つの四元数の成分ごとの差の最大。qと-qは同じ回転なので、近いほうで比べる。"""
    return min(max(abs(x - y) for x, y in zip(a, b)), max(abs(x + y) for x, y in zip(a, b)))


def parse_dumpsys(text: str) -> Quaternion | None:
    """`dumpsys sensorservice` の「Rotation Vector Sensor: last N events」のうち、いちばん新しい（tsが大きい）値
    （x, y, z, w）。読めなければNone。行の形は「\t 1 (ts=621901.63, wall=03:07:32.263) -0.00, 0.00, 0.91, 0.41, 1.57, 」。"""
    lines = text.splitlines()
    start = next((i for i, line in enumerate(lines) if line.startswith("Rotation Vector Sensor: last")), None)
    if start is None:
        return None
    events = []
    for line in lines[start + 1:]:
        match = re.match(r"\s+\d+ \(ts=([\d.]+)[^)]*\)(.*)", line)
        if not match:
            break
        try:
            values = [float(v) for v in match.group(2).split(",") if v.strip()]
        except ValueError:
            return None
        events.append((float(match.group(1)), values))
    if not events:
        return None
    values = max(events)[1]
    if len(values) < 3 or not all(math.isfinite(v) for v in values[:4]):
        return None
    x, y, z = values[:3]
    w = values[3] if len(values) > 3 else math.sqrt(max(0.0, 1 - x * x - y * y - z * z))
    return (x, y, z, w)


def circular_mean_deg(angles) -> float:
    """角度の平均。179度と-179度の平均は0度ではなく180度。"""
    angles = [math.radians(a) for a in angles]
    return math.degrees(math.atan2(sum(map(math.sin, angles)), sum(map(math.cos, angles))))


def heading_unjudgeable(field_ut: float, yaw_sd_deg: float | None) -> str | None:
    """方位を判定できない理由。できるならNone。"""
    low, high = EARTH_FIELD_UT
    if not low <= field_ut <= high:
        return (f"磁気が{field_ut:.0f}µTで、地磁気（{low:.0f}〜{high:.0f}µT）と違う。PCや金属の近くで乱れているか、"
                "磁気センサの校正が済んでいない（端末を8の字に動かすと校正される）")
    if yaw_sd_deg is not None and yaw_sd_deg > MAX_HEADING_DEG:
        return f"端末が方位の精度を±{yaw_sd_deg:.0f}度と見積もっている（imu/dataの方位の分散）"
    return None


def judge(imu: list[tuple[Quaternion, Vector]], mag: list[tuple[Quaternion, Vector]],
          yaw_sd_deg: float | None = None, android: tuple[Quaternion, Quaternion] | None = None) -> dict:
    """imuは（姿勢、加速度）、magは（そのときの姿勢、磁気）の組。中央値で判定する。
    yaw_sd_degはimu/dataの方位の標準偏差、androidは（imu/dataの姿勢、同じころのAndroidの回転ベクトル）。"""
    report = {"samples": {"imu": len(imu), "mag": len(mag)}, "problems": []}
    if not imu and not mag:
        report["problems"].append("imu/dataとmagが届かない")
        return report
    if imu:
        tilt = statistics.median(tilt_error_deg(q, a) for q, a in imu)
        report.update(tilt_deg=tilt, up=statistics.median(up_axis(q) for q, _ in imu),
                      accel_norm=statistics.median(norm(a) for _, a in imu))
        if not tilt <= MAX_TILT_DEG:
            report["problems"].append(f"姿勢から見た重力の向きが、加速度計と{tilt:.1f}度違う（{MAX_TILT_DEG:.0f}度まで）")
    else:
        report["problems"].append("imu/dataが届かない")
    if mag:
        heading = circular_mean_deg(heading_error_deg(q, f) for q, f in mag)
        field_ut = statistics.median(norm(f) for _, f in mag) * 1e6
        report.update(heading_deg=heading, field_ut=field_ut)
        if not (math.isfinite(heading) and math.isfinite(field_ut)):
            report["problems"].append("磁気の値か姿勢が、数でない（NaN）")
        elif why := heading_unjudgeable(field_ut, yaw_sd_deg):
            report["heading_note"] = why
        elif not abs(heading) <= MAX_HEADING_DEG:
            report["problems"].append(f"姿勢から見た磁北が、磁気センサと{heading:+.1f}度違う（{MAX_HEADING_DEG:.0f}度まで）")
    else:
        report["problems"].append("magが届かない（またはimu/dataと時刻が合わない）")
    if android is not None:
        published, raw = android
        diff = rotation_difference(published, raw)
        report["android_diff"] = diff
        if not diff <= MAX_ANDROID_DIFF:
            report["problems"].append(
                f"imu/dataの姿勢{tuple(round(c, 3) for c in published)}が、Androidの回転ベクトル{raw}と違う")
    return report


def pair(imu: list[tuple[int, Quaternion]], mag: list[tuple[int, Vector]], within_ns: int = 500_000_000):
    """磁気の値それぞれに、時刻のいちばん近い姿勢を組む。within_nsより離れていれば捨てる。
    端末は止まっているので、imu/dataのレートを下げていても組めるよう、広めにとる。"""
    imu = sorted(imu)
    stamps = [t for t, _ in imu]
    pairs = []
    for t, field in mag:
        i = bisect.bisect_left(stamps, t)
        nearest = min((j for j in (i - 1, i) if 0 <= j < len(imu)), key=lambda j: abs(stamps[j] - t), default=None)
        if nearest is not None and abs(stamps[nearest] - t) <= within_ns:
            pairs.append((imu[nearest][1], field))
    return pairs


def collect(namespace: str, duration: float, snapshot=None):
    """imu/dataとmagを集める。snapshotを渡すと、最後に購読したまま呼び、その直後に届いた姿勢と組にして返す
    （Androidの回転ベクトルと、ほぼ同じ時刻の姿勢を比べるため）。"""
    import rclpy
    from rclpy.qos import qos_profile_sensor_data
    from sensor_msgs.msg import Imu, MagneticField

    imu, orientations, mag, yaw_sds = [], [], [], []

    def stamp(msg) -> int:
        return msg.header.stamp.sec * 1_000_000_000 + msg.header.stamp.nanosec

    def on_imu(msg: Imu) -> None:
        if msg.orientation_covariance[0] < 0:  # 姿勢なし
            return
        o, a = msg.orientation, msg.linear_acceleration
        q = (o.x, o.y, o.z, o.w)
        imu.append((q, (a.x, a.y, a.z)))
        orientations.append((stamp(msg), q))
        yaw_sds.append(math.degrees(math.sqrt(max(0.0, msg.orientation_covariance[8]))))

    def on_mag(msg: MagneticField) -> None:
        f = msg.magnetic_field
        mag.append((stamp(msg), (f.x, f.y, f.z)))

    rclpy.init()
    node = rclpy.create_node("phone_attitude", start_parameter_services=False)
    try:
        node.create_subscription(Imu, f"{namespace}/imu/data", on_imu, qos_profile_sensor_data)
        node.create_subscription(MagneticField, f"{namespace}/mag", on_mag, qos_profile_sensor_data)
        deadline = node.get_clock().now().nanoseconds + int(duration * 1e9)
        while node.get_clock().now().nanoseconds < deadline:
            rclpy.spin_once(node, timeout_sec=0.1)
        android = None
        if snapshot is not None:
            seen = len(imu)
            raw = snapshot()
            until = node.get_clock().now().nanoseconds + 1_000_000_000
            while len(imu) == seen and node.get_clock().now().nanoseconds < until:
                rclpy.spin_once(node, timeout_sec=0.05)
            if len(imu) > seen:
                android = (imu[seen][0], raw)
    finally:
        node.destroy_node()
        rclpy.shutdown()
    return imu, pair(orientations, mag), (statistics.median(yaw_sds) if yaw_sds else None), android


def describe(report: dict) -> str:
    parts = []
    if "tilt_deg" in report:
        facing = "画面が上" if report["up"] > 0.9 else "画面が下" if report["up"] < -0.9 else f"傾いている（上向き成分{report['up']:.2f}）"
        parts.append(f"重力との差 {report['tilt_deg']:.1f}度（{facing}、加速度の大きさ{report['accel_norm']:.2f}m/s²）")
    if "heading_note" in report:
        parts.append(f"磁北との差 {report['heading_deg']:+.1f}度（判定しない：{report['heading_note']}）")
    elif "heading_deg" in report:
        parts.append(f"磁北との差 {report['heading_deg']:+.1f}度（磁気{report['field_ut']:.0f}µT）")
    if "android_diff" in report:
        parts.append(f"Androidの回転ベクトルとの差 {report['android_diff']:.3f}")
    parts.append(f"imu/data {report['samples']['imu']}件、mag {report['samples']['mag']}件")
    return "、".join(parts)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("-n", "--namespace", required=True)
    parser.add_argument("-d", "--duration", type=float, default=10)
    parser.add_argument("--adb", metavar="SERIAL", help="Androidの回転ベクトルと比べる端末（adb devicesの番号）")
    parser.add_argument("--adb-path", default=shutil.which("adb") or "adb")
    parser.add_argument("--json")
    args = parser.parse_args()
    def snapshot() -> Quaternion | None:
        return parse_dumpsys(subprocess.run(
            [args.adb_path, "-s", args.adb, "shell", "dumpsys", "sensorservice"], capture_output=True,
            text=True, encoding="utf-8", errors="replace", timeout=30).stdout)

    imu, mag, yaw_sd, android = collect(args.namespace, args.duration, snapshot if args.adb else None)
    if args.adb and (android is None or android[1] is None):
        sys.exit("dumpsys sensorservice に回転ベクトルの値がないか、その後にimu/dataが届かない（アプリが動いていて、IMUがONか）")
    report = judge(imu, mag, yaw_sd, android)
    print(describe(report))
    for problem in report["problems"]:
        print("不合格", problem)
    print("不合格" if report["problems"] else "合格")
    if args.json:
        with open(args.json, "w", encoding="utf-8") as f:
            json.dump(report, f, ensure_ascii=False, indent=2)
    sys.exit(bool(report["problems"]))
