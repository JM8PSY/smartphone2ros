# 開発計画：汎用ROS 2向けAndroidスマホセンシングデバイス化

## 0. ゴール
Pixel 7aにアプリを入れて起動し、PCのZenohルータを指定するだけで、PCから次のことができる状態にする。
- `ros2 node list` にスマホのノードが出る
- `ros2 topic echo` や `rviz2` でセンサ値が見える
- `robot_localization`、VIO、SLAMなどの既存パッケージにそのまま入力できる

LAN、LTE、Tailscaleのどの経路でも動き、複数台を同時に使えること。

## 1. 構成

```
phone-ros2-sensor/
├── CLAUDE.md
├── docs/
│   ├── PLAN.md               ← この文書
│   ├── protocol-notes.md     ← Phase 0で作る。rmw_zenohの通信仕様を実測でまとめたもの
│   ├── topics.ja.md          ← トピックの一覧（下の表を正とする）。topics.mdは英訳
│   └── checklists/           ← 人の確認が要る手順
├── android/                  ← Gradleマルチモジュール
│   ├── core-cdr/             ← 純Kotlin（JVM）。CDRエンコーダとメッセージ定義
│   ├── core-ros/             ← 純Kotlin。rmw_zenohの通信仕様（キー、liveliness、attachment、GID）とNode/Publisher/Subscriptionの抽象
│   ├── sensors/              ← Android依存。各センサソース
│   └── app/                  ← UI、設定、ForegroundService
├── ros2_ws/src/phone_sensor_bringup/   ← PC側：launch、rviz設定、zenohd設定、検証スクリプト
│   (必要になったら phone_sensor_msgs/ ← BLEなどの独自msg)
└── tools/
    ├── sniff/                ← PythonのZenohでキーとペイロードをダンプする
    └── typehash/             ← インストール済みmsgのJSONから型ハッシュを抜き出してKotlin定数を生成する
```

## 2. rmw_zenohの通信仕様（出発点。Phase 0で必ず実測して確かめる）
出典：ros2/rmw_zenoh `docs/design.md`

- **トピックのキー**：`<domain_id>/<fully_qualified_name>/<type_name>/<type_hash>`
  - 例：`0/chatter/std_msgs::msg::dds_::String_/RIHS01_df66...1a18`
  - 型ハッシュはREP-2016の`RIHS01_`形式。PCの`/opt/ros/jazzy/share/<pkg>/msg/<Type>.json`に入っているので、`tools/typehash`で抜き出す。
- **liveliness token**
  - ノード：`@ros2_lv/<domain_id>/<session_id>/<node_id>/<node_id>/NN/<enclave>/<namespace>/<node_name>`
  - Pub/Sub：`@ros2_lv/<domain_id>/<session_id>/<node_id>/<entity_id>/<MP|MS>/<enclave>/<namespace>/<node_name>/<qualified_name>/<type_name>/<type_hash>/<qos>`
  - 名前の中の`/`は`%`に置き換える。QoS文字列は`qos_to_keyexpr`の形式。**同じQoSのPCノードからキャプチャした文字列を正とする。**
- **attachment**（publishごとに付ける）：seq（int64、LE）＋時刻（UNIXエポックからのns、int64、LE）＋GIDの長さ（1バイト、16）＋GID（16バイト）
- **ペイロード**：CDR。先頭にエンコーディングヘッダ（LEなら`00 01 00 00`）が付く想定。実測で確かめる。

## 3. トピック設計（初期値）
既定の名前空間は `/phone/<device_name>`（例 `/phone/pixel7a`）。ノード名は `phone_sensor_node`。
frame_idの接頭辞は `<device_name>_`。

| トピック | 型 | 既定レート | QoS | フェーズ |
|---|---|---|---|---|
| `imu/data` | sensor_msgs/Imu（orientationは回転ベクトルから） | 200Hz | SensorData | 2 |
| `imu/data_raw` | sensor_msgs/Imu（orientation共分散 -1） | 200Hz | SensorData | 2 |
| `mag` | sensor_msgs/MagneticField | 50Hz | SensorData | 2 |
| `pressure` | sensor_msgs/FluidPressure | 10Hz | SensorData | 2 |
| `illuminance` | sensor_msgs/Illuminance | 5Hz | SensorData | 2 |
| `gnss/fix` | sensor_msgs/NavSatFix | 1Hz | SensorData | 2 |
| `gnss/vel` | geometry_msgs/TwistWithCovarianceStamped | 1Hz | SensorData | 2 |
| `camera/image_raw/compressed` | sensor_msgs/CompressedImage（JPEG） | 15〜30Hz | SensorData | 3 |
| `camera/camera_info` | sensor_msgs/CameraInfo | 画像と同期 | SensorData | 3 |
| `/tf_static` | tf2_msgs/TFMessage | latched | TransientLocal | 3 |
| `battery` | sensor_msgs/BatteryState | 1Hz | 既定 | 4 |
| `/diagnostics` | diagnostic_msgs/DiagnosticArray | 1Hz | 既定 | 4 |
| `cmd/say` ほか（購読） | std_msgs/String など | – | 既定 | 5 |
| `serial/rx`、`serial/tx`（購読） | std_msgs/UInt8MultiArray | – | 既定 | 5 |
| `arcore/pose`、`arcore/odom` | PoseStamped / Odometry | 30Hz | SensorData | 6 |
| `arcore/depth` | sensor_msgs/Image（16UC1） | 5〜15Hz | SensorData | 6 |
| `ble/scan` | phone_sensor_msgs/BleScan（独自） | 1Hz | 既定 | 6 |
| `wifi/scan` | phone_sensor_msgs/WifiScan（独自） | 0.2Hz | 既定 | 6 |

カメラは超広角（13MP、120°）を既定にする。メインカメラは設定で切り替えられるようにする。

## 4. フェーズ

### Phase 0：環境構築とプロトコルの実測（PCのみ）
- [x] PCにJazzyとrmw_zenoh_cppを入れ、talker/listenerが動くことを確かめる
- [x] rmw_zenohに同梱のzenohのバージョンを調べ、zenoh-kotlin-androidのバージョンを決める
- [x] `tools/sniff`：Pythonのzenoh（pipの`eclipse-zenoh`、同じバージョン）でルータに接続し、`**`のデータと`@ros2_lv/**`のlivelinessをダンプする
- [x] talker（std_msgs/String）と、SensorDataQoSでImuを出すテスト用Pythonノードをキャプチャし、キー、liveliness、attachment、ペイロードをhexで保存する（`android/core-cdr/src/test/resources/golden/`）
- [x] `tools/typehash`：使う予定の全msg型の型ハッシュを抜き出し、`TypeHashes.kt`を生成する
- [x] 結果を`docs/protocol-notes.md`にまとめる

**完了条件**：golden payload（String、Header、Imu、NavSatFix、CompressedImage）とliveliness文字列の実例がそろい、仕様メモに矛盾がないこと。

### Phase 1：最小構成（文字列を1本流す）
- [x] Gradleのマルチモジュールを作る（Kotlin、minSdk 30、targetSdk 35、zenoh-kotlin-android）
- [x] `core-cdr`：プリミティブ、string、配列、ネストした構造体のアラインメント。std_msgs/String、Header、builtin_interfaces/Timeを実装
- [x] `core-ros`：Node（ZIDからsession_id、node/entity IDの採番、GIDの生成）、Publisher（キーの組み立て、liveliness tokenの宣言、attachmentの付与）
- [x] app：ルータのエンドポイント（例 `tcp/192.168.x.x:7447`）を入力して接続し、`/phone/pixel7a/chatter`に1Hzで送る

**完了条件**
- `./gradlew :core-cdr:test :core-ros:test`がgoldenと一致して通る
- PCで`ros2 node list`にスマホのノードが出て、`ros2 topic echo`で文字列が見える
- アプリを終了するとノードが一覧から消える（livelinessの取り消し）

### Phase 2：基本センサとフォアグラウンドサービス
- [x] `ForegroundService`（type：`location|dataSync`）とWakeLock。画面を消しても送信が続くこと
- [x] SensorManagerでIMU、磁気、気圧、照度、回転ベクトルを取る。200Hzを超える場合は`HIGH_SAMPLING_RATE_SENSORS`権限を使う
- [x] Imuは、加速度とジャイロを最も近いタイムスタンプ同士で組み合わせる（またはジャイロ基準で補間する）。共分散は既定値を設定で変えられるようにする
- [x] **時刻**：`SensorEvent.timestamp`（elapsedRealtimeNanos基準）をROS時刻に変換する。起動時と定期的に`SystemClock.elapsedRealtimeNanos()`と`System.currentTimeMillis()`の対応を取り、オフセットを平滑化する
- [x] GNSS：FusedではなくLocationManagerの`GPS_PROVIDER`。NavSatFixの共分散はaccuracyから作る
- [x] 送信はセンサごとに専用スレッドで行い、詰まったら古いものを捨てる（best effort）

**完了条件**
- `ros2 topic hz`でimu/dataが200Hz±5%で安定（5分間）
- rviz2でImuの姿勢表示が端末の回転に追従する（チェックリストで人が確認する）
- 画面を消して10分たっても途切れない

### Phase 3：カメラとキャリブレーション情報
- [x] Camera2で超広角を640x480から1280x720、JPEGで送る（エンコードはハードウェア優先。品質とレートは設定で変える）
- [x] 画像のタイムスタンプは`SENSOR_TIMESTAMP`。`SENSOR_INFO_TIMESTAMP_SOURCE`がREALTIMEかどうかで変換方法を変える
- [x] CameraInfo：`LENS_INTRINSIC_CALIBRATION`と`LENS_DISTORTION`から作り、出力解像度に合わせてスケールする。値が取れない場合はPCで`camera_calibration`を使って校正し、その結果を読み込めるようにする
- [x] `/tf_static`：`base_link`→`imu_link`→`camera_link`。`LENS_POSE_*`が取れれば使い、取れなければ設定値

**完了条件**：`rqt_image_view`で15Hz以上、遅延0.3秒未満（画面にストップウォッチを映して測る）。camera_infoの値が妥当であること。

### Phase 4：設定、運用、複数台
- [x] 設定画面：ルータのエンドポイント、domain_id、名前空間、センサごとのON/OFFとレート
- [x] QRコードで設定を読み込む（PC側に設定JSONからQRを作るスクリプトを置く）
- [x] ネットワークが切り替わったとき（Wi-Fi⇔LTE）の自動再接続。Tailscale経由の接続を確認する
- [x] BatteryStateと、温度や送信レート、ドロップ数を`/diagnostics`に出す。熱スロットリングを検知したらカメラのレートを自動で下げる
- [x] `ros2_ws/src/phone_sensor_bringup`：zenohdの設定、rvizの設定、複数台向けのlaunch

**完了条件**：2台（なければ1台＋エミュレータ）を別々の名前空間で同時に動かせる。Wi-FiをOFFにしてLTEに切り替えたら30秒以内に復帰する。

### Phase 5：逆方向（購読と出力）
- [x] `core-ros`にSubscription（MS）を追加する
- [x] `cmd/say`（TTS）、`cmd/vibrate`、`cmd/display`（画面に文字を出す）、`cmd/torch`
- [x] USB-OTGシリアル中継（usb-serial-for-android）：`serial/tx`で受けたバイト列をマイコンに送り、マイコンからの受信は`serial/rx`に出す。ボーレートは設定で決める

**完了条件**：PCから`ros2 topic pub`で端末がしゃべる。Arduinoのエコーバックが`serial/rx`に返ってくる。

### Phase 6：拡張センサ
- [x] ARCore：姿勢（PoseStamped、Odometry）、Depth API（16UC1）。ARCore使用中はCamera2と共有カメラ設定にする
- [x] BLEスキャンとWi-Fiスキャン：`phone_sensor_msgs`（独自msg）をPC側に作ってビルドし、型ハッシュを`tools/typehash`で取り込む
- [x] GNSSの生データ（`GnssMeasurementsEvent`）は、余裕があれば独自msgで出す

**完了条件**：rviz2でARCoreの軌跡が端末の動きと一致する。BLEビーコンのRSSIがトピックで見える。

### Phase 7：評価と公開
- [x] 遅延と送信レートの計測スクリプト。端末の時刻とPCの時刻の差も記録する
- [ ] 24時間の連続稼働試験（メモリリーク、発熱、ドロップの記録）
- [ ] READMEとセットアップ手順、Apache-2.0で公開

## 5. リスクと対策
| リスク | 対策 |
|---|---|
| rmw_zenohの仕様がバージョンで変わる | 仕様は`core-ros`の1か所に閉じ込める。goldenテストをCIで回し、Jazzy以外のディストリビューションへの対応は後回し |
| zenoh-kotlinとPCのzenohのバージョンが合わない | Phase 0でバージョンを固定し、`docs/protocol-notes.md`に記録する |
| CDRのアラインメントの間違い | goldenとバイト単位で比較するテスト。新しい型を足すときは必ずgoldenを追加する |
| センサやカメラのタイムスタンプの基準が違う | 基準を判定して変換する。変換後の時刻とPCの受信時刻の差を`/diagnostics`に出す |
| Androidのバックグラウンド制限 | ForegroundService、バッテリー最適化の除外を案内する画面 |
| 発熱 | 温度を見て自動でレートを落とす。長時間試験で上限を決める |

## 6. 進め方（Claude CLIへの指示）
- 各フェーズの最初に、そのフェーズのタスクをTODOに分け、終わるたびにこの文書のチェックボックスを更新する
- 完了条件のうち人が見る必要があるものは`docs/checklists/phaseN.md`に手順を書いて止まる。人が確認したら次へ進む
- 仕様に迷ったら、記憶で補わずにPC側の本物のノードをキャプチャして確かめる

## 7. 状況（2026-12-12）
実装は、Phase 0から7まで済んでいる（チェックの付いていない項目を除く）。
実機の確認は、別のエージェントによるコードのレビュー（5回）と、実機を壊しにいく試験（2回）を繰り返し、見つかったものを直した。
2026-12-12に、実機のPixel 7a（Android 13、USBでadb reverse）で、自動で確かめられる完了条件を確かめた。
まとめて確かめるには `tools/device/acceptance.py`（[checklists/](checklists/README.md#自動で確かめられる分)）。

| フェーズ | 確かめたこと | まだ（人が見る、またはこの端末の環境ではできない） |
|---|---|---|
| 1 | ノードが出て、止めると約3秒で消える（実機） | – |
| 2 | 実機でIMU 200.0Hz（最初は158Hzで、直した）。画面を消してDozeに入れた10分間、途切れない。権限を拒否しても動く。置いたままの姿勢が重力とAndroidの回転ベクトルに合う | rvizで回転についてくるか、磁気の乱れていない場所での方位、屋外のGNSS、USBを抜いてWi-Fiでの連続稼働 |
| 3 | 超広角（画角104度）、1280x720、30Hzを頼んで29.86Hz、遅延の中央値約115ms。camera_infoが画角と合う | 見た目の遅延、TFの向き、紙を写したfxの確認 |
| 4 | ルータを再起動すると、約4秒で戻る（実機）。2台同時、Wi-Fiからモバイル回線（エミュレータ） | QRコード、Tailscale、LTE、実際の発熱（端末にSIMとWi-Fiの登録がない）、自動起動（`acceptance.py autostart`。アプリの更新での自動起動は実機で確かめたが、再起動はまだ） |
| 5 | 読み上げの合成、振動、ライト（カメラを使っている間も）、画面の文字（実機） | 音が聞こえる、Arduino |
| 6 | BLE、Wi-Fiスキャン、GNSSの生データ（屋内で衛星0）。ARCoreが開き、追えない理由を出す（実機） | ARCoreの軌跡と深度（端末を手で動かす） |
| 7 | 計測と連続稼働試験のスクリプト。実機で30分の連続稼働に合格（USB給電） | 24時間の試験 |

### 計画から変えたこと
- **minSdkは30ではなく33**：zenoh-kotlin-android 1.10.2が、Android 13からあるクラスを使う。API 31では接続した瞬間に落ちた
- **ForegroundServiceの種類は `dataSync` ではなく `connectedDevice`**：targetSdk 35の `dataSync` は24時間で合計6時間までに制限され、連続稼働と両立しない
- **画像のframe_idは `camera_link` ではなく `camera_optical_frame`**：REP-103の約束。`camera_link` の子として出す
- **ARCoreを使う間の画像は、Camera2の共有カメラではなくARCoreから直接取る**：目的（同時に使えること）は同じで、仕組みがずっと単純になる
- **メッセージの時刻は、既定でルータ（PC）の時計に合わせる**：計画では端末の時計だった。実機はネットワークにつながっておらず、
  時計が3年ずれていた。rmw_zenohdが中継するデータに付ける時刻を使い、NTPと同じ考え方で測る（docs/protocol-notes.md 10章）。
  PC側にノードは置かない。設定の `clockFromRouter` をfalseにすると、計画どおり端末の時計を使う
- **計画にない設定を足した：`autoStart`**（端末の起動時に自動で始める）。`BootReceiver`で`BOOT_COMPLETED`と
  `MY_PACKAGE_REPLACED`を受ける。Android 15は、起動時にcameraの種類でForegroundServiceを始めることを禁じているので、
  使える種類（`connectedDevice`だけなど）まで落として始め、アプリが開かれて種類が増えたら、センサを開き直す
- 計画にないトピックを足した：`arcore/camera_info`（深度を点群にするのに要る）、`gnss/raw`（「余裕があれば」の分）、`/tf`（設定でONにしたとき）
