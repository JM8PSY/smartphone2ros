# トピック一覧

[English](topics.md) | **日本語**

名前空間は、既定で `/phone/<端末名>`（例 `/phone/pixel7a`）。ノード名は `phone_sensor_node`。
`/` で始まるものは、名前空間の外に出る。frame_idには `<端末名>_` が付く（例 `pixel7a_imu_link`）。

## スマホが出すもの

| トピック | 型 | 既定のレート | QoS | 既定 |
|---|---|---|---|---|
| `imu/data` | sensor_msgs/Imu（姿勢付き） | 200Hz | SensorData | ON |
| `imu/data_raw` | sensor_msgs/Imu（姿勢なし。`orientation_covariance[0]` が-1） | 200Hz | SensorData | ON |
| `mag` | sensor_msgs/MagneticField | 50Hz | SensorData | ON |
| `pressure` | sensor_msgs/FluidPressure | 10Hz | SensorData | ON |
| `illuminance` | sensor_msgs/Illuminance | 5Hz | SensorData | ON |
| `gnss/fix` | sensor_msgs/NavSatFix | 1Hz | SensorData | ON |
| `gnss/vel` | geometry_msgs/TwistWithCovarianceStamped | 1Hz | SensorData | ON |
| `gnss/raw` | phone_sensor_msgs/GnssRaw | 1Hz | SensorData | OFF |
| `camera/image_raw/compressed` | sensor_msgs/CompressedImage（JPEG） | 15Hz | SensorData | ON |
| `camera/camera_info` | sensor_msgs/CameraInfo | 画像と同じ | SensorData | ON |
| `arcore/pose` | geometry_msgs/PoseStamped | 30Hz | SensorData | OFF |
| `arcore/odom` | nav_msgs/Odometry | 30Hz | SensorData | OFF |
| `arcore/depth` | sensor_msgs/Image（16UC1、ミリメートル） | 10Hz | SensorData | OFF |
| `arcore/camera_info` | sensor_msgs/CameraInfo（深度画像の内部パラメータ） | 深度と同じ | SensorData | OFF |
| `ble/scan` | phone_sensor_msgs/BleScan | 1Hz | 既定 | OFF |
| `wifi/scan` | phone_sensor_msgs/WifiScan | 新しい結果が出たとき | 既定 | OFF |
| `serial/rx` | std_msgs/UInt8MultiArray | 届いたとき | 既定 | OFF |
| `battery` | sensor_msgs/BatteryState | 1Hz | 既定 | ON |
| `/diagnostics` | diagnostic_msgs/DiagnosticArray | 1Hz | 既定 | ON |
| `/tf_static` | tf2_msgs/TFMessage | 起動時 | TRANSIENT_LOCAL | ON |
| `/tf` | tf2_msgs/TFMessage（`arcore_odom`→`base_link`） | 30Hz | 既定 | OFF |

QoSの「SensorData」はBEST_EFFORTで深さ5、「既定」はRELIABLEで深さ10。SensorDataのトピックは、
購読側もBEST_EFFORTにする（rclpyなら `qos_profile_sensor_data`）。rmw_zenohではRELIABLEで購読しても届くが、
ほかのrmwではつながらない組み合わせなので、頼らないほうがよい。

## スマホが受けるもの

| トピック | 型 | 動き |
|---|---|---|
| `cmd/say` | std_msgs/String | 読み上げる。空なら止める |
| `cmd/vibrate` | std_msgs/Int32 | その長さ（ミリ秒、最大10秒）だけ振動する。0以下なら止める |
| `cmd/torch` | std_msgs/Bool | ライトを点ける、消す |
| `cmd/display` | std_msgs/String | アプリの画面に大きく出す。空なら消す |
| `serial/tx` | std_msgs/UInt8MultiArray | USBシリアルに送る（設定でONにしたとき） |

```bash
ros2 topic pub --once /phone/pixel7a/cmd/say std_msgs/msg/String "{data: 充電してください}"
```

## 座標系（TF）

```
base_link ─ imu_link ─┬─ gnss_link
                      └─ camera_link ─ camera_optical_frame
arcore_odom ─ base_link   （ARCoreを使い、TFを出す設定にしたとき）
```

- `imu_link`：Androidの端末座標。画面の右がx、上がy、手前がz。`base_link` から見た取り付け位置は、設定の `mount` で決める
- `camera_link`：カメラの前がx、左がy、上がz（REP-103）。`camera_optical_frame` は、画像の右がx、下がy、奥がz。画像の `frame_id` はこちら
- 画像は受光面の向きのまま送るので、端末を縦に持つと横倒しになる。向きはTFが表している
- `imu/data` の姿勢は、東がx、北がy、上がz（北は磁北）。方位（z軸まわり）の分散 `orientation_covariance[8]` は、
  端末が見積もった方位の精度の2乗が設定の分散より大きければ、そちらになる。PCや金属の近く、または磁気センサの校正が
  済んでいないと（端末を8の字に動かすと校正される）、方位は磁北から大きくずれる（実機で、磁気118µTの机の上で55度。
  端末は精度をπ/2＝±90度と出し、分散は2.467rad²になった。π/2は、端末が方位を分からないとするときの値と思われる）。
  方位を使うときは、この分散を見る。傾き（roll、pitch）は磁気によらない
- `arcore_odom`：ARCoreを始めた場所が原点。zは重力の逆向き、xは始めたときに背面カメラが向いていた方向（水平にしたもの）

## 単位と、分からない値

- 時刻は、すべてセンサが測った時刻（`header.stamp`）。既定では、ルータ（rmw_zenohdを動かしているPC）の時計に合わせて付ける。
  端末がネットワークにつながらず時計がずれていても（実機で3年ずれていた）、PCのノードと同じ時刻になる。
  USBでつないだPixel 7aで、往復1〜2ミリ秒で測れた。設定の `clockFromRouter` をfalseにすると、端末の時計をそのまま使う
- `/diagnostics` の `<端末名>: clock` に、どちらの時計か（`source`）、端末の時計がPCより進んでいる量（`phone_ahead_ms`）、
  測ったときの往復（`round_trip_ms`）が出る。端末の時計を使う設定で、PCと0.5秒以上ずれていると警告になる。
  ルータの時計を60秒以上測れていないときも、警告になる
- 1台のルータに、時計の合っていないPCが何台もつながると、ルータの時計は一番進んだもの（0.5秒まで）に引っ張られる。
  アプリは一時的に引っ張られた間の測り方を捨てるが、ずっと続くと、その進んだ時計に合わせる。
  PCどうしはNTP（chronyなど）で時計を合わせておくこと
- `gnss/fix` の高さは、WGS84楕円体からの高さ（海抜ではない）。共分散は、端末が出す68%の精度から計算する
- `gnss/vel` は、東がx、北がyの対地速度。上下と回転は測っていないので、分散に大きな値（1e6）を入れてある。
  frame_idは `gnss_link` だが、値は端末の向きによらない。robot_localizationの `twist0` は機体から見た速度として扱うので、
  そのまま入れず、向きで回してから使う
- `camera_info` のKがすべて0なら、校正していないという意味
- カメラの `encoder` が `auto` なら、ハードウェアでJPEGを作る。ただし間に合わないとき、または頼んだ大きさをハードウェアで出せず、
  ソフトウェアならもっと近い大きさを出せるとき（ソフトウェアで間に合う、1280x720・30Hz相当までの画素の速さのとき）は、
  ソフトウェアで作る。Pixel 7aのメインとインカメラは、ハードウェアでは
  1920x1080より小さく出せないので、1280x720や640x480はソフトウェアになる（1280x720・30HzでCPUを約1コア使う。
  640x480を頼んで1920x1440が出ると、通信量は約30倍になる）。超広角の1280x720はハードウェアで出せる
- ARCoreが位置を追えていない間（始めた直後、暗い、模様がない）は、`arcore/pose`、`arcore/odom`、`arcore/depth` は出ず、
  `/diagnostics` の `<端末名>: app` が理由つきで警告になる。`camera_link` のTFも、最初に追えたときに出る。
  ARCoreから取る画像の遅延は、Camera2より約100ms長い（実機で約230ms）
- `battery` の、端末が教えてくれない項目はNaN

## 設定の項目（QRコードやadbで渡すJSON）

書いた項目だけが変わる（`phonectl.py start --reset` だけは、既定値から始める）。例：`{"router":"tcp/192.168.1.10:7447","imu":{"rateHz":100},"gnss":{"enabled":false}}`

| 項目 | 既定 | 説明 |
|---|---|---|
| `router` | なし | Zenohルータ。`tcp/<アドレス>:7447` |
| `domainId` | 0 | `ROS_DOMAIN_ID` と同じ値 |
| `deviceName` | 機種名から作る | 名前空間とframe_idに使う。WindowsのPC（RoboStack）では12文字以内にする（長いトピック名でrclpyが落ちる。protocol-notes.mdの9章）。`namespace` を決めるなら、それを19文字以内にする |
| `namespace` | 空 | 空なら `/phone/<deviceName>` |
| `clockFromRouter` | true | 時刻をルータ（PC）の時計に合わせる。falseなら端末の時計 |
| `autoStart` | false | 端末の起動時（とアプリの更新後）に、アプリを開かずに始める。画面ロックを解除してから始まる。自動で始めた分は、Androidがカメラと位置情報を使わせないので、画像とGNSSは、アプリを一度開くまで出ない（[常駐と自動起動](../README.ja.md#常駐と自動起動)） |
| `imu`、`mag`、`pressure`、`illuminance`、`gnss`、`battery`、`diagnostics`、`ble`、`wifi` | 上の表 | `{"enabled":真偽,"rateHz":数}` |
| `imuVariance` | | `orientation`（rad²）、`angularVelocity`、`linearAcceleration` の分散 |
| `gnssRaw` | false | `gnss/raw` を出す |
| `camera` | | `enabled`、`rateHz`、`lens`（`ultra_wide`、`main`、`front`）、`width`、`height`、`jpegQuality`、`encoder`（`auto`、`hardware`、`software`）、`calibration`、`pose` |
| `camera.calibration` | null | `make_qr --calibration` が作る校正値 |
| `camera.pose` | null | `imu_link` から見た `camera_link`。`x`、`y`、`z`（m）と `roll`、`pitch`、`yaw`（度） |
| `arcore` | | `enabled`、`depthRateHz`（0なら出さない）、`publishTf` |
| `commands` | true | `cmd/` を受け付ける。[セキュリティ](../README.ja.md#セキュリティ)を見ること |
| `serial` | | `enabled`、`baudRate` |
| `mount` | 原点 | `base_link` から見た `imu_link`。項目は `camera.pose` と同じ |
