# phone-ros2-sensor

Androidスマホを、ROS 2のセンサノードにするアプリです。PCから見ると普通のROS 2ノードに見えるので、
`ros2 topic echo`、`rviz2`、`robot_localization`、VIOやSLAMのパッケージに、そのままつなげます。

- IMU（200Hz）、磁気、気圧、照度、GNSS、カメラ（JPEGとcamera_info）、電池、TFを送ります
- 必要なら、ARCoreの自己位置と深度、BLEとWi-Fiのスキャン、GNSSの生データ、USBシリアルの中継も使えます
- PCから、読み上げ、振動、ライト、文字の表示を頼めます
- 画面を消しても動き続け、ネットワークが切り替わっても自動でつなぎ直します

スマホに rcl や DDS は載せず、PC側に変換用のノードも置きません。アプリが
[rmw_zenoh](https://github.com/ros2/rmw_zenoh) の通信仕様を直接話します（[実測した仕様](docs/protocol-notes.md)）。

トピック、TF、設定項目の一覧は [docs/topics.md](docs/topics.md) にあります。

## 必要なもの

- スマホ：Android 13以降（Pixel 7a向けに作っています）
- PC：ROS 2 Jazzyと `rmw_zenoh_cpp`。Ubuntu 24.04か、[RoboStack](https://robostack.github.io/)を使ったWindows
- アプリのビルド：JDK 17とAndroid SDK（platform 36）

## 使い方

### 1. PC側を用意する

```bash
sudo apt install ros-jazzy-rmw-zenoh-cpp
export RMW_IMPLEMENTATION=rmw_zenoh_cpp        # 使うすべての端末で設定する
ros2 daemon stop                               # 別のRMWで起動済みのデーモンが残っていると、ノードが見えない

cd ros2_ws
rosdep install --from-paths src --ignore-src -y
colcon build --symlink-install && source install/setup.bash

ros2 launch phone_sensor_bringup router.launch.py
```

Windowsでは、代わりに [tools/ros-env](tools/ros-env/pixi.toml) のpixi環境を使います（[手順](#windowsで使う)）。

> Zenohルータには、認証も暗号化もありません。信頼できるネットワークか、Tailscaleなどの中で使ってください。
> `listen:=tcp/<Tailscaleのアドレス>:7447` を付けると、LANからは受けず、Tailscaleの中とこのPCからだけ受けます。

### 2. アプリを入れる

スマホの開発者向けオプションで「USBデバッグ」をONにし、USBでつないで許可してから：

```bash
cd android
./gradlew :app:installRelease
```

開発や自動試験に使う `installDebug` には、adbから設定を渡して動かす入口が入っています。

### 3. つなぐ

PCで設定のQRコードを表示し、アプリの「QRコードで設定を読み込む」で写して、「開始」を押します。

```bash
ros2 run phone_sensor_bringup make_qr --set deviceName=pixel7a
```

手で入れるなら、「PCのルータ」に `tcp/<PCのアドレス>:7447` を入れます。

### 4. 見る

```bash
ros2 node list                                           # /phone/pixel7a/phone_sensor_node
ros2 topic echo /phone/pixel7a/imu/data --qos-profile sensor_data
ros2 launch phone_sensor_bringup phones.launch.py devices:=pixel7a router:=false   # rviz2
```

複数台を使うときは、アプリの端末名を変えて、`devices:=pixel7a,pixel8` のように並べます。

## よくあること

| 症状 | 見るところ |
|---|---|
| 「ルータにつながりません」 | PCとスマホが同じネットワークにいるか。PCのファイアウォールがTCP 7447を通すか。ルータが動いているか |
| アプリは「接続済み」なのに、PCでノードが見えない | その端末で `RMW_IMPLEMENTATION=rmw_zenoh_cpp` を設定したか。`ros2 daemon stop` をしたか。`ROS_DOMAIN_ID` とアプリのdomain IDが同じか |
| LANを使えない | デバッグビルドを入れ、USBでつないで `python3 tools/device/phonectl.py start --usb`。adb経由でルータにつながる |
| 長く動かすと止まる | アプリの画面から「電池の最適化の設定」を開き、対象から外す |
| `camera_info` のKが0 | 端末に校正値がない。[校正の手順](docs/checklists/phase3.md#カメラの校正) で作って読み込ませる |
| Wi-Fiスキャンが遅い | Androidの制限（2分に4回）。開発者向けオプションの「Wi-Fiスキャン スロットリング」を切る |

## 測る

```bash
# レート、途切れ、遅延。時刻はPCの時計に合わせてあるので、遅延はそのまま測れる
# （設定で端末の時計を使うようにしたときは、--adb <端末番号> を付けると、時計の差を測って補正する）
ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 300 --expect "imu/data=200±5%"

# 24時間の連続稼働試験
ros2 run phone_sensor_bringup soak -n /phone/pixel7a --hours 24 --out soak.jsonl
```

## Windowsで使う

[pixi](https://pixi.sh/)とVisual Studio 2022（C++によるデスクトップ開発）を入れ、リポジトリの直下で実行します。

```bat
pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\colcon.bat
pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\ws.bat ros2 launch phone_sensor_bringup router.launch.py
```

Windowsだけの制限は、[docs/protocol-notes.md](docs/protocol-notes.md) の9章にあります。

## 開発する

```
android/core-cdr    メッセージとCDRのシリアライズ（純Kotlin）
android/core-ros    rmw_zenohの通信仕様、再接続（純Kotlin）
android/sensors     センサの取得
android/app         画面、設定、ForegroundService
ros2_ws             PC側のパッケージと独自メッセージ
tools/sniff         本物のROS 2ノードの通信をキャプチャして、goldenを作る
tools/interop       Kotlinの実装を、PC上で本物のROS 2とつないで照合する
tools/device        adbでアプリを動かす
```

```bash
(cd android && ./gradlew :core-cdr:test :core-ros:test :sensors:testDebugUnitTest :app:testDebugUnitTest)
python3 -m pytest                 # tools/ と ros2_ws。ROS 2の環境で、ビルドしたros2_wsを読み込んでから
python3 -m pytest tools/interop   # JAVA_HOMEが要る
```

メッセージの型を足すときは、必ず `tools/sniff` で本物のノードからgoldenを取ってください。
通信仕様の細部を記憶で書かない、というのがこのプロジェクトの決まりです（[CLAUDE.md](CLAUDE.md)）。

## ライセンス

[Apache License 2.0](LICENSE)
