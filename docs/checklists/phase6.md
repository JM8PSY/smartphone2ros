# Phase 6：ARCore、BLE、Wi-Fi、GNSSの生データ

[共通の準備](README.md#共通の準備)をしてから始める。

- [ ] **ARCoreの軌跡が、端末の動きと一致する**

  1. アプリの設定で「ARCore」をONにして開始する。初めてなら、ARCoreのインストール画面が出る
  2. rvizを開き、Fixed Frameを `pixel7a_arcore_odom` にして、`pixel7a arcore` の表示（Odometry）にチェックを入れる

     ```bash
     ros2 launch phone_sensor_bringup phones.launch.py devices:=pixel7a router:=false
     ```

  3. 模様のある明るい部屋で、端末を前に1m、左に1m動かして、もとの場所に戻す。
     矢印が、x（赤）に約1m、y（緑）に約1m進み、始めた場所から数cm以内に戻る

  結果：

- [ ] **深度**：`ros2 topic hz /phone/pixel7a/arcore/depth` が5Hz以上。端末を少し動かしてから、1m先の壁に向け、
  画像の中央の値（ミリメートル）が1000に近い。結果：

- [ ] **深度の内部パラメータ**：`depth_image_proc` の `point_cloud_xyz` で、`arcore/depth` と `arcore/camera_info` を点群にし、
  幅の分かる箱を写す。rvizで測った幅と高さが、実物と1割以内で合う（深度画像とカメラ画像の縦横比が違う端末での確認）。結果：

- [ ] **ARCoreを使っている間も、`camera/image_raw/compressed` が届く**（レンズはメインになる）。結果：

- [ ] **BLE**：設定で「BLEスキャン」をONにする。`ros2 topic echo /phone/pixel7a/ble/scan` に周りの機器が出て、
  ビーコンに近づくと `rssi` が0に近づく。結果：

- [ ] **Wi-Fi**：設定で「Wi-Fiスキャン」をONにする。`wifi/scan` に、周りのアクセスポイントが出る。結果：

- [ ] **GNSSの生データ**：設定で「GNSSの生の測定値」をONにし、屋外に置く。`gnss/raw` に、測位に使った衛星が並ぶ。結果：
