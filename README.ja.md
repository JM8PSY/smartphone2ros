# phone-ros2-sensor

[English](README.md) | **日本語**

Androidスマホを、ROS 2のセンサノードにするアプリです。PCから見ると普通のROS 2ノードに見えるので、
`ros2 topic echo`、`rviz2`、`robot_localization`、VIOやSLAMのパッケージに、そのままつなげます。

- IMU（200Hz）、磁気、気圧、照度、GNSS、カメラ（JPEGとcamera_info）、電池、TFを送ります
- 必要なら、ARCoreの自己位置と深度、BLEとWi-Fiのスキャン、GNSSの生データ、USBシリアルの中継も使えます
- PCから、読み上げ、振動、ライト、文字の表示を頼めます
- 画面を消しても動き続け、ネットワークが切り替わっても自動でつなぎ直します
- 設定でONにすれば、端末の電源を入れたときにアプリを開かずに始まります（[常駐と自動起動](#常駐と自動起動)）

スマホに rcl や DDS は載せず、PC側に変換用のノードも置きません。アプリが
[rmw_zenoh](https://github.com/ros2/rmw_zenoh) の通信仕様を直接話します（[実測した仕様](docs/protocol-notes.md)）。

トピック、TF、設定項目の一覧は [docs/topics.ja.md](docs/topics.ja.md) にあります。

## 必要なもの

- スマホ：Android 13以降、arm64（Pixel 7a向けに作っています。[対応端末](#対応端末)）
- PC：ROS 2 Jazzyと `rmw_zenoh_cpp`。Ubuntu 24.04か、[RoboStack](https://robostack.github.io/)を使ったWindows
- アプリのビルド：JDK 17とAndroid SDK（platform 36）

## ほかの方法との違い

スマホをROS 2につなぐ方法はいくつかあり、**どこにソフトを置くか**が違います。

| | スマホ側 | PC側に要るもの | ROS |
|---|---|---|---|
| **これ** | 純Kotlin。rmw_zenohの通信仕様を直接話す | zenohルータ（`rmw_zenoh_cpp` 同梱） | 2（Jazzy） |
| [sensors_for_ros](https://github.com/sloretz/sensors_for_ros) | ネイティブ。端末にrcl/DDSを載せる | なし | 2（Humble） |
| [jros2 Cellphone Sensor Bridge](https://discourse.openrobotics.org/t/jros2-cellphone-sensor-bridge-native-ros-2-nodes-on-android/54804) | Fast DDS（jros2-android） | なし | 2 |
| [asr-android-runtime](https://github.com/ShreyasDamase/asr-android-runtime) | Cyclone DDS | なし | 2 |
| [androsid](https://github.com/JuliusSchneiders/androsid) | Termux上のROS 2コンテナ＋Kotlinアプリ | なし | 2 |
| [ros2-mobile-sensor-bridge](https://github.com/VedantC2307/ros2-mobile-sensor-bridge)、[phone_sensors_bridge](https://index.ros.org/r/phone_sensors_bridge/) | ブラウザだけ（アプリを入れない） | 変換用のノード | 2 |

この方式の良いところは、**端末にネイティブのミドルウェアを積まないこと**です。NDKのツールチェーンも、
DDSのクロスビルドも、Termuxも要らず、アプリはKotlinだけでビルドできます。PC側に変換用のノードを置かないので、
`ros2 node list` に普通のノードとして出て、名前空間もQoSもTFもROS 2の作法どおりに扱えます。

代わりに、**PC側が `rmw_zenoh_cpp` であることが条件**です。ROS 2の既定のRMWはまだFast DDSなので、
すでにDDSで動いている環境に足すなら、[sensors_for_ros](https://github.com/sloretz/sensors_for_ros) や
jros2 のほうが向いています。また、依存しているのは公開APIではなく**実測した通信仕様**なので、
上流が変わると黙って壊れ得ます（[下記](#通信仕様への依存について)）。

ROS 1 時代にも [uma-ros-android](https://github.com/gruizmudarra/uma-ros-android) や
[HHU_ROS_Sensor](https://github.com/YuchenWu61/HHU_ROS_Sensor) といったものがあります。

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

> [!WARNING]
> Zenohルータには、既定で認証も暗号化もありません。先に[セキュリティ](#セキュリティ)を読んでください。

### 2. アプリを入れる

[Releases](../../releases) から `phone-ros2-sensor-<版>.apk` を落として入れます。

```bash
adb install -r phone-ros2-sensor-0.1.0.apk
sha256sum -c SHA256SUMS.txt        # 落としたものを確かめる
```

自分でビルドするなら、スマホの開発者向けオプションで「USBデバッグ」をONにし、USBでつないで許可してから：

```bash
cd android
./gradlew :app:installRelease
```

開発や自動試験に使う `installDebug` には、adbから設定を渡して動かす入口が入っています。
配布用のAPKの作り方は [docs/releasing.md](docs/releasing.md) にあります。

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

## VRで見る

Meta Questのブラウザで、センサの値を数値パネルとして目の前に並べられます（`tools/vr/`）。
ROS 2はいりません。スマホが流しているのと同じzenohのキーとCDRを直接読むので、
PC側にブリッジのノードは増えず、`ros2 node list` にも出ません。

```bash
pip install "eclipse-zenoh==1.10.2" xxhash

# rmw_zenohdが動いているとき（普段の使い方）
python3 tools/vr/server.py --endpoint tcp/127.0.0.1:7447

# ルータを立てずに、これだけで受けるとき
python3 tools/vr/server.py --listen
```

出てきたURL（`https://<PCのIP>:8443/`）を、Questのブラウザで開いて「VRで見る」を押します。
姿勢、動き、磁気、気圧、照度、GNSS、速度、電池、診断の9枚が、目の前の円弧に並びます。
パネルには値のほかに、実測のレートと遅れが出ます。止まったトピックは灰色になります。

WebXRは**HTTPSかlocalhostでないと動きません**。そのため既定では自己署名の証明書でHTTPS配信します
（初回だけ、Quest側で証明書の警告を［詳細］→［アクセスする］で通す）。
QuestをUSBでPCにつなげるなら、警告を出さずに済みます。

```bash
python3 tools/vr/server.py --endpoint tcp/127.0.0.1:7447 --http
adb -s <Questの端末番号> reverse tcp:8443 tcp:8443   # Quest側でhttp://localhost:8443/を開く
```

スマホが無いときは、キャプチャ（golden）を流してパネルの見た目だけ確かめられます。

```bash
python3 tools/vr/server.py --listen &
python3 tools/vr/replay.py
```

手順と、人が見て確かめることは [docs/checklists/vr.md](docs/checklists/vr.md) にあります。

## 常駐と自動起動

「開始」を押すと、アプリはフォアグラウンドサービスとして常駐します。画面を消しても、アプリの画面を閉じても、
送信は続きます。止めるのは、アプリの「停止」か、通知の「停止」です（送信中の通知は、Androidの決まりで消せません）。

設定の「端末の起動時に自動で始める」をONにすると、**端末の電源を入れたとき**と**アプリを更新したとき**に、
アプリを開かなくても始まります。保存された設定をそのまま使うので、先に一度「開始」まで確かめておいてください。
QRコードやadbで渡すなら `{"autoStart": true}` です。

ただし、Androidの決まりで次の制限があります。

- **画面ロック（PINなど）を設定していると、一度解除するまで始まりません。** 解除の要らない端末では、起動してすぐ始まります
- **自動で始めた分は、カメラとGNSSが出ません**（Androidは、画面に出ていないアプリにカメラと位置情報を使わせません。
  Android 15は、起動時にカメラ用のサービスを始めること自体を禁じています）。アプリを一度開くと、その場で開き直して出ます。
  IMU、磁気、気圧、照度、電池、診断、`cmd/` の受け付け、シリアルの中継は、開かなくても動きます
- **電池の最適化の対象から外してください**（アプリの画面の下のボタンから開けます）。対象のままだと、Androidが止めることがあります。
  メーカー独自の省電力があると、それも切る必要があります（[対応端末](#対応端末)）

始められなかったときは、「送信が止まりました」という通知が出ます。

## 対応端末

**確かめてあるのは Pixel 7a（Android 13）の1機種だけです。** 2026-12-12に、この端末で
`tools/device/acceptance.py` の全項目と、24時間の連続稼働を通しています。

必要条件は Android 13以降（`minSdk 33`。`zenoh-kotlin-android` が使う `java.lang.ref.Cleaner` が
API 33からのため）と arm64 です。

**ほかの端末はベストエフォート**です。動くはずですが、Androidは機種ごとの差が大きく、次のところで割れます。

| 割れるところ | 何が起きるか |
|---|---|
| センサのタイムスタンプの基準 | `header.stamp` がずれる。`/diagnostics` の `clock` を見る |
| カメラのHAL | ハードウェアJPEGの最小の大きさが違う。頼んだ大きさより大きい画像が返り、通信量が増える |
| メーカー独自の省電力 | Doze対象外にしてもサービスが殺される。Samsung、Xiaomi、OPPOなどで報告が多い領域 |
| Wi-Fiスキャンの制限 | 頼んだレートで出ない |
| 磁気センサの校正 | 方位が大きくずれる（Pixel 7aでも、磁気の強い場所では55度ずれました） |

この方針でやっています。

- 機種ごとの不具合の**報告は歓迎**します。ただし、こちらで再現できない端末について、
  **修正を約束はできません**
- 機種ごとの差を埋めるプルリクエストは歓迎します。確かめた端末とAndroidのバージョンを書いてください
- 動いた報告もうれしいです。この表に足します

報告には、次を付けてください。

```bash
adb shell getprop ro.product.model; adb shell getprop ro.build.version.release
adb logcat -s PhoneRos2
adb shell dumpsys sensorservice | head -50
ros2 topic echo /diagnostics --once        # PC側
```

## セキュリティ

> [!WARNING]
> **Zenohルータには、既定で認証も暗号化もありません。TCP 7447 をインターネットに開けないでください。**
> 届く範囲にいる誰でも、トピックを購読でき、端末に命令を送れます。

このアプリが流すものには、**個人に関わるデータが含まれます**。カメラの画像、GNSSによる現在地、
周囲のWi-FiアクセスポイントとBLE機器のスキャン結果です。ルータにつながれば誰でも読めます。

- **信頼できるネットワークの中か、[Tailscale](https://tailscale.com/) などのVPNの中だけで使ってください。**
  `listen:=tcp/<Tailscaleのアドレス>:7447` を付けると、LANからは受けず、Tailscaleの中とこのPCからだけ受けます
- `cmd/` のトピック（読み上げ、振動、ライト、画面表示）は、ルータに届く誰でも端末を動かせるということです。
  要らなければ、設定で `{"commands": false}` にして切ってください
- 同じく、要らないセンサは切ってください。カメラ、GNSS、Wi-Fi、BLEは `{"camera": {"enabled": false}}`
  のように個別に止められます（GNSS、BLE、Wi-Fiは既定でONのものとOFFのものがあります。[一覧](docs/topics.ja.md)）
- QRコードに入るのはルータのアドレスと設定だけで、秘密は含みません
- 権限（カメラ、位置情報、BLE、通知）は実行時に要求し、拒否されても落ちません。
  拒否した分のトピックは出ず、`/diagnostics` に理由が出ます

ルータに認証と暗号化（mTLS）を付けたい場合は、zenohの
[設定](https://github.com/eclipse-zenoh/zenoh/blob/main/DEFAULT_CONFIG.json5) で指定できますが、
このリポジトリではまだ試していません。

## 通信仕様への依存について

このアプリが依存しているのは、ROS 2の公開APIではなく、**PCの本物のrmw_zenohノードから実測した通信仕様**です
（キーの形、liveliness token、attachment、CDR）。上流がこれを変えると、黙って壊れ得ます。

そのため、このリポジトリには次を置いてあります。

- [docs/protocol-notes.md](docs/protocol-notes.md)：実測した仕様と、その根拠
- `tools/sniff`：本物のROS 2ノードの通信をキャプチャして、golden payloadを作る
- `tools/interop`：Kotlinの実装を、PC上の本物のROS 2とつないで照合する（CIで毎回動かしています）

壊れたときに**気づける**ようにしてありますが、壊れないことは保証できません。
ROS 2 Jazzy と、`docs/protocol-notes.md` に書いたバージョンのzenohで確かめています。

同じ問題は、rcl を使わずにROS 2グラフに参加しようとすると必ず出ます
（[rmw_zenoh#580](https://github.com/ros2/rmw_zenoh/issues/580)）。
Rustには [hiroz](https://github.com/0x53A/hiroz) という、同じことをしている実装があります。

## よくあること

| 症状 | 見るところ |
|---|---|
| 「ルータにつながりません」 | PCとスマホが同じネットワークにいるか。PCのファイアウォールがTCP 7447を通すか。ルータが動いているか |
| アプリは「接続済み」なのに、PCでノードが見えない | その端末で `RMW_IMPLEMENTATION=rmw_zenoh_cpp` を設定したか。`ros2 daemon stop` をしたか。`ROS_DOMAIN_ID` とアプリのdomain IDが同じか |
| LANを使えない | デバッグビルドを入れ、USBでつないで `python3 tools/device/phonectl.py start --usb`。adb経由でルータにつながる |
| 長く動かすと止まる | アプリの画面から「電池の最適化の設定」を開き、対象から外す |
| 再起動しても自動で始まらない | 設定の「端末の起動時に自動で始める」がONか。画面ロックを解除したか。電池の最適化から外したか。`adb logcat -s PhoneRos2` に「自動で始める」が出るか |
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

英語と日本語のドキュメントは、対になっています（`README.md` と `README.ja.md`、
`docs/topics.md` と `docs/topics.ja.md`）。片方だけ直さないでください。

## ライセンス

[Apache License 2.0](LICENSE)
