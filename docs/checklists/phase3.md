# Phase 3：カメラ

[共通の準備](README.md#共通の準備)をしてから始める。

- [x] **どのレンズが使われたか**：`adb logcat -s PhoneRos2 | grep カメラ` に、画角と解像度、JPEGの作り方、時刻の基準が出る。
  Pixel 7aの超広角なら、画角が100度を超えるはず。結果：2026-12-12、Pixel 7a（Android 13）。`カメラ: 0/3 画角104度 1280x720 JPEG=ハードウェア（1枚16ms） 時刻の基準=1`

- [x] **15Hz以上**

  ```bash
  python3 tools/device/phonectl.py start --usb --set deviceName=pixel7a --set 'camera={"rateHz":30}'
  ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 60 --expect "camera/image_raw/compressed>=15"
  ```

  結果：2026-12-12、Pixel 7a（Android 13）。29.86Hz、送ってからPCに届くまでの遅延（露光の始まりから）は中央値114〜127ms。合格。
  なお、15Hzを頼むと14.86Hzになる（センサの1コマが67.3ms。捨てているのではない）

- [ ] **見た目の遅延が0.3秒未満**：PCの画面にストップウォッチを出し、スマホのカメラで写す。`rqt_image_view`
  （トピックは `/phone/pixel7a/camera/image_raw/compressed`）を横に並べ、両方が写るようにスクリーンショットを撮って差を読む。結果：

- [ ] **TFとカメラの向き**：rvizのTF表示で、`pixel7a_camera_optical_frame` の青（z）が端末の背面を向く。
  端末を横向き（カメラが上）に持つと、画像が正立する。結果：

- [ ] **camera_infoの値**：`ros2 topic echo --once /phone/pixel7a/camera/camera_info` で、Kの `fx`（1番目）と `cx`（3番目）を見る。
  `cx` は幅の半分に近いこと。`fx` は、測った値と比べる：幅の分かる物（A4の紙の長辺なら0.297m）を、カメラから1mの所に
  画像の中央で正面向きに置き、写った幅の画素数を数える。`fx ≒ 画素数 x 1.0 / 0.297` から1割以内ならよい。
  合わなければ、またはKが0なら、下の校正をする。結果：2026-12-12、Pixel 7a（Android 13）。1280x720で fx=fy=497.3、cx=643.1、cy=357.0（幅の半分は640）。
  fxから計算した水平の画角は104度で、ログの画角と合う。紙を写して測る確認は、まだ

## カメラの校正

端末に校正値がないとき、または、もっと正確な値が要るとき。実際に使うレンズと解像度で行う。

1. チェッカーボード（例：内側の角が8x6、1マス25mm）を印刷し、平らな板に貼る
2. `camera_calibration` は圧縮していない画像しか読めないので、展開しながら実行する

   ```bash
   sudo apt install ros-jazzy-camera-calibration ros-jazzy-image-transport
   ros2 run image_transport republish --ros-args -p in_transport:=compressed -p out_transport:=raw \
     -r in/compressed:=/phone/pixel7a/camera/image_raw/compressed -r out:=/calib/image
   ros2 run camera_calibration cameracalibrator --size 8x6 --square 0.025 --no-service-check --ros-args -r image:=/calib/image
   ```

   超広角でも、まず既定の `plumb_bob` で試す。周辺が合わなければ `-k 3` を付ける
3. ボードを動かして、X、Y、Size、Skewがすべて緑になったら「CALIBRATE」、次に「SAVE」。`/tmp/calibrationdata.tar.gz` に `ost.yaml` が入る
4. アプリに読み込ませる

   ```bash
   ros2 run phone_sensor_bringup make_qr --calibration ost.yaml --no-router
   ```

   アプリの「QRコードで設定を読み込む」で写す。カメラの欄に「PCで校正した値を使います」と出れば、次の開始から使われる。
   解像度を変えても、縦横比が同じなら自動で換算する
