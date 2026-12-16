# CLAUDE.md — phone-ros2-sensor

Androidスマホ（Pixel 7a）を汎用のROS 2センサノードにするプロジェクト。
詳しい計画は `docs/PLAN.md` にある。作業を始める前に必ず全部読むこと。

## 方式（変更しないこと）
- スマホ側は **Kotlin＋zenoh-kotlin-android** を使う。rclやDDSをAndroidに載せる方式は採らない。
- PC側は **ROS 2 Jazzy＋rmw_zenoh_cpp**。スマホはrmw_zenohと同じ通信仕様（キー形式、liveliness token、attachment、CDR）を直接話す。PCから見て「普通のROS 2ノード」に見えることがゴール。
- ブリッジ用のノードをPC側に置く方式（JSONをPCで受けて変換する、など）は採らない。

## 作業ルール
1. `docs/PLAN.md` のフェーズを順番に進める。完了条件を満たすまで次のフェーズに進まない。
2. **プロトコルの細部は記憶で書かない。** キー形式、型ハッシュ、QoS文字列、attachmentは、PCの本物のrmw_zenohノードから取ったキャプチャ（`tools/sniff/`）で確かめる。確かめた結果は `docs/protocol-notes.md` に記録する。
3. CDRのシリアライズは純Kotlin（JVM）のモジュールに分け、キャプチャしたgolden payloadとバイト単位で一致するかを単体テストで確かめる。
4. 実機（Pixel 7a）やPCのROS 2で確認が要る作業は、自動で確認できる範囲（`adb`、`ros2 topic hz/echo`、スクリプト）まで自動化する。人の目が要る作業（rvizで見る、端末を動かす等）は `docs/checklists/phaseN.md` に手順を書き、そこで止めて報告する。
5. 1タスクごとにコミットする。メッセージは日本語で可。
6. 権限（カメラ、位置情報、BLE、通知）は実行時に要求し、拒否されてもアプリが落ちないようにする。
7. 公開用のドキュメントは英語と日本語が対になっている（`README.md`と`README.ja.md`、`docs/topics.md`と
   `docs/topics.ja.md`）。**片方だけ直さない。** 日本語を先に直してから英語に反映する。
   開発用のドキュメント（`docs/PLAN.md`、`docs/protocol-notes.md`、`docs/checklists/`）は日本語のみでよい。
8. 配布するAPKは、`docs/releasing.md` のとおりタグをpushして作る。デバッグ用の鍵で署名したAPKを配らない。

## 環境の前提
- 開発PC：Ubuntu 24.04、ROS 2 Jazzy、`ros-jazzy-rmw-zenoh-cpp`、Android SDK/Studio、adb
- 端末：Pixel 7a（Android 14以降）。USBデバッグを有効にし、PCとはUSBまたは同じLAN、もしくはTailscaleでつなぐ。
- zenoh-kotlin-androidの要件：minSdk 30。ライブラリのバージョンは、PC側rmw_zenohに同梱されたzenohのメジャー・マイナーバージョンに合わせる（Phase 0で確認する）。

## よく使うコマンド
```bash
# PC側
export RMW_IMPLEMENTATION=rmw_zenoh_cpp
ros2 run rmw_zenoh_cpp rmw_zenohd          # ルータ（tcp/7447で待ち受け）
ros2 node list; ros2 topic list -t
ros2 topic hz /phone/pixel7a/imu/data
# Android
./gradlew :app:installDebug
./gradlew :core-cdr:test :core-ros:test
adb logcat -s PhoneRos2
adb shell dumpsys sensorservice
```
