# Phase 4：ネットワークの切り替えと複数台

エミュレータ2台での同時動作、Wi-Fiからモバイル回線への切り替え（約2.4秒で復帰）、QRコードの読み取りは確認済み。
ここでは、実際の回線で確かめる。

- [ ] **QRコード**：`ros2 run phone_sensor_bringup make_qr --set deviceName=pixel7a` をPCに表示し、アプリで写す。
  ルータの欄にPCのアドレスが入る。開始を押して「ルータに接続済み」になる。結果：

- [ ] **Tailscale経由**：PCとスマホの両方でTailscaleをつなぎ、スマホのWi-Fiを切ってLTEにする。

  ```bash
  ros2 launch phone_sensor_bringup router.launch.py listen:=tcp/$(tailscale ip -4):7447
  ros2 run phone_sensor_bringup make_qr --router tcp/$(tailscale ip -4):7447 --set deviceName=pixel7a
  ```

  つながって、PCの `ros2 node list` に出て、値が届く。結果：

- [ ] **Wi-FiからLTEへの切り替えで、30秒以内に復帰**：Tailscaleでつないだまま、measureを動かしている間にWi-Fiを切る。

  ```bash
  ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 120 --max-gap imu/data=30
  ```

  結果：

- [ ] **2台同時**：2台目の端末名を変えて動かし、`phones.launch.py devices:=pixel7a,<2台目>` で両方の姿勢と画像が見える。結果：

- [ ] **熱**：カメラを30Hzにして、直射日光を避けた場所で30分動かす。`/diagnostics` の `thermal` が `moderate` 以上になると、
  カメラのレートが自動で下がる（`adb logcat -s PhoneRos2` に「熱：」と出る）。冷えて1分たつと戻る。結果：

- [ ] **自動起動（人が見る分）**：設定の「端末の起動時に自動で始める」をONにして開始し、端末を再起動する
  （`acceptance.py autostart` が、ノードが現れるところまでは自動で確かめる）。
  端末にSIMかWi-Fiを登録しておき、USBをつながずに確かめる。

  1. 電源を入れて放置すると、アプリを開かなくても `ros2 node list` に出て、`imu/data` が届く。結果：
  2. そのとき、画像（`camera/image_raw/compressed`）と `gnss/fix` は届かない（カメラは `/diagnostics` の `problems` と
     `adb logcat -s PhoneRos2` に理由が出る）。結果：
  3. アプリを開くと、その場で画像とGNSSが出始める（開き直すので、レートは数え直しになる）。結果：
  4. 電池の最適化の対象に戻すと、起動時に止められるか（止められたら「送信が止まりました」の通知が出る）。結果：
