# phone-ros2-sensor

**English** | [日本語](README.ja.md)

Turn an Android phone into a ROS 2 sensor node. From your PC it looks like an ordinary ROS 2 node, so
`ros2 topic echo`, `rviz2`, `robot_localization`, and VIO/SLAM packages work with it directly.

- Publishes IMU (200 Hz), magnetometer, barometer, illuminance, GNSS, camera (JPEG + `camera_info`), battery, and TF
- Optionally: ARCore pose and depth, BLE and Wi-Fi scans, raw GNSS measurements, and a USB serial relay
- Accepts commands from ROS 2: text-to-speech, vibration, torch, on-screen text
- Keeps running with the screen off, and reconnects by itself when the network changes
- Optionally starts itself when the phone boots, without the app being opened (see [Running in the background and starting at boot](#running-in-the-background-and-starting-at-boot))

**No rcl or DDS on the phone, and no translating node on the PC.** The app speaks the
[rmw_zenoh](https://github.com/ros2/rmw_zenoh) wire protocol directly
(see the [protocol notes measured from a real node](docs/protocol-notes.md)).

Topics, TF frames, and every config key are listed in [docs/topics.md](docs/topics.md).

## Requirements

- Phone: Android 13 or later, arm64 (developed against a Pixel 7a — see [Supported devices](#supported-devices))
- PC: ROS 2 Jazzy with `rmw_zenoh_cpp`. Ubuntu 24.04, or Windows via [RoboStack](https://robostack.github.io/)
- To build the app: JDK 17 and the Android SDK (platform 36)

## How this compares

There are several ways to get phone sensors into ROS 2. They differ in **where the software lives**.

| | On the phone | Needed on the PC | ROS |
|---|---|---|---|
| **This project** | Pure Kotlin, speaks the rmw_zenoh wire protocol | A zenoh router (ships with `rmw_zenoh_cpp`) | 2 (Jazzy) |
| [sensors_for_ros](https://github.com/sloretz/sensors_for_ros) | Native app with rcl/DDS cross-compiled onto the device | — | 2 (Humble) |
| [jros2 Cellphone Sensor Bridge](https://discourse.openrobotics.org/t/jros2-cellphone-sensor-bridge-native-ros-2-nodes-on-android/54804) | Fast DDS via the jros2-android stack | — | 2 |
| [asr-android-runtime](https://github.com/ShreyasDamase/asr-android-runtime) | Cyclone DDS | — | 2 |
| [androsid](https://github.com/JuliusSchneiders/androsid) | A ROS 2 container under Termux plus a Kotlin app | — | 2 |
| [ros2-mobile-sensor-bridge](https://github.com/VedantC2307/ros2-mobile-sensor-bridge), [phone_sensors_bridge](https://index.ros.org/r/phone_sensors_bridge/) | Browser only, no app to install | A translating node | 2 |

What this approach buys you is that **nothing native has to be built for the device**: no NDK toolchain,
no cross-compiled DDS, no Termux — the app builds from Kotlin alone. And because there is no translating
node on the PC, the phone shows up in `ros2 node list` as a normal node, with ROS 2 namespaces, QoS, and TF
behaving the way they should.

What it costs you is that **the PC side must be `rmw_zenoh_cpp`**. ROS 2 still defaults to Fast DDS, so if
you are adding a phone to a working DDS system, [sensors_for_ros](https://github.com/sloretz/sensors_for_ros)
or jros2 will fit better. This project also depends on an **observed** wire format rather than a public API,
which can break silently — see [Depending on an observed wire protocol](#depending-on-an-observed-wire-protocol).

From the ROS 1 era there are also [uma-ros-android](https://github.com/gruizmudarra/uma-ros-android)
and [HHU_ROS_Sensor](https://github.com/YuchenWu61/HHU_ROS_Sensor).

## Getting started

### 1. Set up the PC

```bash
sudo apt install ros-jazzy-rmw-zenoh-cpp
export RMW_IMPLEMENTATION=rmw_zenoh_cpp        # set this in every shell that talks to the phone
ros2 daemon stop                               # a daemon started under another RMW hides the node

cd ros2_ws
rosdep install --from-paths src --ignore-src -y
colcon build --symlink-install && source install/setup.bash

ros2 launch phone_sensor_bringup router.launch.py
```

On Windows, use the pixi environment in [tools/ros-env](tools/ros-env/pixi.toml) instead
(see [Running on Windows](#running-on-windows)).

> [!WARNING]
> The zenoh router has no authentication and no encryption by default.
> Read [Security](#security) before you start it.

### 2. Install the app

Download `phone-ros2-sensor-<version>.apk` from [Releases](../../releases).

```bash
adb install -r phone-ros2-sensor-0.1.0.apk
sha256sum -c SHA256SUMS.txt        # verify what you downloaded
```

To build it yourself, enable "USB debugging" in the phone's developer options, connect it over USB,
accept the prompt, then:

```bash
cd android
./gradlew :app:installRelease
```

`installDebug` additionally exposes an entry point for driving the app from `adb`, used by the automated
tests. See [docs/releasing.md](docs/releasing.md) for how the distributed APKs are built and signed.

### 3. Connect

Show the configuration QR code on the PC, scan it from the app with "Load settings from QR code",
then press Start.

```bash
ros2 run phone_sensor_bringup make_qr --set deviceName=pixel7a
```

To type it in by hand, put `tcp/<PC address>:7447` into the router field.

### 4. Look at the data

```bash
ros2 node list                                           # /phone/pixel7a/phone_sensor_node
ros2 topic echo /phone/pixel7a/imu/data --qos-profile sensor_data
ros2 launch phone_sensor_bringup phones.launch.py devices:=pixel7a router:=false   # rviz2
```

For several phones, give each a different device name and list them: `devices:=pixel7a,pixel8`.

## Viewing in VR

You can lay the sensor values out as numeric panels in front of you in the Meta Quest browser
(`tools/vr/`). ROS 2 is not required: the viewer reads the same zenoh keys and CDR payloads the
phone publishes, so it adds no bridge node on the PC and does not show up in `ros2 node list`.

```bash
pip install "eclipse-zenoh==1.10.2" xxhash

# when rmw_zenohd is running (the usual setup)
python3 tools/vr/server.py --endpoint tcp/127.0.0.1:7447

# when you would rather not run a router at all
python3 tools/vr/server.py --listen
```

Open the URL it prints (`https://<PC address>:8443/`) in the Quest browser and press
"VRで見る" (Enter VR). Nine panels — attitude, motion, magnetic field, pressure, illuminance,
GNSS, velocity, battery and diagnostics — are arranged on an arc in front of you. Each panel shows
the measured rate and latency alongside the values, and goes grey when its topic stops.

WebXR only works in a **secure context (HTTPS or localhost)**, so the server uses a self-signed
certificate by default; the first time, accept the warning on the headset (Advanced → Proceed).
If you can connect the Quest to the PC over USB, you can avoid the warning entirely:

```bash
python3 tools/vr/server.py --endpoint tcp/127.0.0.1:7447 --http
adb -s <Quest serial> reverse tcp:8443 tcp:8443   # then open http://localhost:8443/ on the Quest
```

With no phone at hand, you can replay the captured golden payloads to check the panels:

```bash
python3 tools/vr/server.py --listen &
python3 tools/vr/replay.py
```

The steps, and what a person has to look at, are in [docs/checklists/vr.md](docs/checklists/vr.md)
(Japanese).

## Running in the background and starting at boot

Pressing Start runs the app as a foreground service. Publishing continues with the screen off and with the
app's window closed. It stops when you press Stop, either in the app or in its notification (Android does not
let the app hide that notification while it is publishing).

Turn on "start when the phone boots" (`autoStart`) and the app starts publishing **after a reboot** and
**after the app is updated**, without being opened. It uses the saved settings as they are, so get it working
with Start once first. Over QR code or adb the key is `{"autoStart": true}`.

Android imposes these limits on it:

- **With a screen lock (a PIN and so on), nothing starts until you unlock the phone once.** On a phone that
  needs no unlocking, it starts right after boot
- **A run started this way publishes no images and no GNSS.** Android does not let an app that has no window
  on screen use the camera or location, and Android 15 forbids starting a camera foreground service at boot
  outright. Opening the app reopens both on the spot. IMU, magnetometer, barometer, illuminance, battery,
  diagnostics, the `cmd/` topics, and the serial relay all run without the app being opened
- **Exempt the app from battery optimization** (there is a button for it at the bottom of the app's screen).
  While it is optimized, Android may stop it. A vendor's own power saving has to be turned off as well
  (see [Supported devices](#supported-devices))

If it could not start, the app posts a "publishing stopped" notification.

## Supported devices

**Only one model has actually been tested: a Pixel 7a running Android 13.** On 2026-12-12 it passed every
check in `tools/device/acceptance.py` plus a 24-hour soak test.

The hard requirements are Android 13 or later (`minSdk 33`, because `zenoh-kotlin-android` uses
`java.lang.ref.Cleaner`, added in API 33) and arm64.

**Every other device is best effort.** It should work, but Android varies a lot between models, and these
are the places where it diverges:

| Where devices differ | What you see |
|---|---|
| Sensor timestamp base | `header.stamp` is offset. Check `clock` in `/diagnostics` |
| Camera HAL | The minimum hardware-JPEG size differs, so you get larger frames than you asked for and more traffic |
| Vendor power management | The foreground service is killed even when exempted from Doze. Commonly reported on Samsung, Xiaomi, and OPPO |
| Wi-Fi scan throttling | Scans do not arrive at the requested rate |
| Magnetometer calibration | Heading is far off (even on the Pixel 7a it was 55° out in a magnetically noisy spot) |

The policy for this repository:

- **Device-specific bug reports are welcome.** But fixes **cannot be promised** for devices that cannot
  be reproduced here.
- Pull requests that close device-specific gaps are welcome. Say which device and Android version you tested.
- Reports that it *worked* are welcome too — they get added to this section.

Please include the following in a report:

```bash
adb shell getprop ro.product.model; adb shell getprop ro.build.version.release
adb logcat -s PhoneRos2
adb shell dumpsys sensorservice | head -50
ros2 topic echo /diagnostics --once        # on the PC
```

## Security

> [!WARNING]
> **The zenoh router has no authentication and no encryption by default. Do not expose TCP 7447 to the
> internet.** Anyone who can reach it can subscribe to every topic and send commands to the phone.

What this app publishes **includes personal data**: camera images, your GNSS position, and scans of
nearby Wi-Fi access points and BLE devices. Anyone attached to the router can read all of it.

- **Run it only on a network you trust, or inside a VPN such as [Tailscale](https://tailscale.com/).**
  Passing `listen:=tcp/<tailscale address>:7447` makes the router refuse the LAN and accept only
  connections from inside the tailnet and from the local machine.
- The `cmd/` topics (speech, vibration, torch, on-screen text) mean anyone who can reach the router can
  actuate the phone. Turn them off with `{"commands": false}` if you do not need them.
- Likewise, turn off sensors you do not need: `{"camera": {"enabled": false}}`, and the same for `gnss`,
  `wifi`, and `ble`. (Some are off by default already — see [docs/topics.md](docs/topics.md).)
- The QR code carries only the router address and settings. It contains no secrets.
- Permissions (camera, location, BLE, notifications) are requested at runtime, and denying them does not
  crash the app. The corresponding topics simply do not appear, and `/diagnostics` says why.

Zenoh itself can do mTLS and authentication through its
[configuration](https://github.com/eclipse-zenoh/zenoh/blob/main/DEFAULT_CONFIG.json5),
but that has not been tried in this repository yet.

## Depending on an observed wire protocol

This app does not build on a public ROS 2 API. It builds on the wire protocol **measured from a real
rmw_zenoh node on a PC** — key expressions, liveliness tokens, attachments, and CDR. If upstream changes
any of that, this app can break silently.

So the repository carries the means to notice:

- [docs/protocol-notes.md](docs/protocol-notes.md) — the measured specification and the evidence for it
- `tools/sniff` — captures traffic from real ROS 2 nodes and turns it into golden payloads
- `tools/interop` — checks the Kotlin implementation against real ROS 2 on a PC (run on every CI build)

Breakage will be *detected*, but it cannot be *prevented*. Verified against ROS 2 Jazzy and the zenoh
version recorded in `docs/protocol-notes.md`.

Anyone joining a ROS 2 graph without rcl hits this same wall
([rmw_zenoh#580](https://github.com/ros2/rmw_zenoh/issues/580)).
[hiroz](https://github.com/0x53A/hiroz) does the equivalent in Rust.

## Troubleshooting

| Symptom | Where to look |
|---|---|
| "Cannot connect to the router" | Are the PC and phone on the same network? Does the PC firewall allow TCP 7447? Is the router running? |
| App says connected, but the node is invisible on the PC | Did you set `RMW_IMPLEMENTATION=rmw_zenoh_cpp` in that shell? Did you run `ros2 daemon stop`? Do `ROS_DOMAIN_ID` and the app's domain ID match? |
| No usable LAN | Install the debug build, connect over USB, and run `python3 tools/device/phonectl.py start --usb`. It reaches the router through adb |
| Stops after running for a while | From the app, open the battery optimization settings and exempt it |
| Nothing starts after a reboot | Is "start when the phone boots" on? Did you unlock the phone? Is the app exempt from battery optimization? Does `adb logcat -s PhoneRos2` show it starting? |
| `camera_info` has an all-zero K | The device has no calibration. Produce one with the [calibration steps](docs/checklists/phase3.md) and load it |
| Wi-Fi scans are slow | An Android limit (4 scans per 2 minutes). Turn off "Wi-Fi scan throttling" in developer options |

## Measuring

```bash
# Rate, dropouts, and latency. Timestamps follow the PC clock, so latency is directly measurable.
# (If you configured the phone to use its own clock, add --adb <serial> to measure and correct the offset.)
ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 300 --expect "imu/data=200±5%"

# 24-hour soak test
ros2 run phone_sensor_bringup soak -n /phone/pixel7a --hours 24 --out soak.jsonl
```

## Running on Windows

Install [pixi](https://pixi.sh/) and Visual Studio 2022 (Desktop development with C++), then run from
the repository root:

```bat
pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\colcon.bat
pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\ws.bat ros2 launch phone_sensor_bringup router.launch.py
```

Windows-only limitations are in section 9 of [docs/protocol-notes.md](docs/protocol-notes.md).

## Development

```
android/core-cdr    Messages and CDR serialization (pure Kotlin)
android/core-ros    The rmw_zenoh wire protocol and reconnection (pure Kotlin)
android/sensors     Sensor acquisition
android/app         UI, settings, foreground service
ros2_ws             PC-side packages and custom messages
tools/sniff         Captures real ROS 2 traffic and builds golden payloads
tools/interop       Checks the Kotlin implementation against real ROS 2 on a PC
tools/device        Drives the app over adb
```

```bash
(cd android && ./gradlew :core-cdr:test :core-ros:test :sensors:testDebugUnitTest :app:testDebugUnitTest)
python3 -m pytest                 # tools/ and ros2_ws. Source a ROS 2 env and the built ros2_ws first
python3 -m pytest tools/interop   # needs JAVA_HOME
```

When adding a message type, always capture a golden payload from a real node with `tools/sniff`.
The rule in this project is that protocol details are never written from memory ([CLAUDE.md](CLAUDE.md)).

The English and Japanese documents are pairs (`README.md` / `README.ja.md`,
`docs/topics.md` / `docs/topics.ja.md`). Please do not update only one side.
The Japanese files are the ones maintained first; if the two ever disagree on an exact figure, trust
the Japanese and please file an issue.

Internal development documents (`docs/PLAN.md`, `docs/protocol-notes.md`, `docs/checklists/`) are in
Japanese only. `docs/protocol-notes.md` is mostly tables, captured byte strings, and key expressions,
so it is usable without reading Japanese.

## License

[Apache License 2.0](LICENSE)
