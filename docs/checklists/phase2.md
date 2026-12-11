# Phase 2：IMU、GNSS、画面を消しても続くこと

[共通の準備](README.md#共通の準備)をしてから始める。

- [x] **200Hz±5%で5分間**（エミュレータは100Hzまでなので、実機でしか確かめられない）

  ```bash
  ros2 run phone_sensor_bringup measure -n /phone/pixel7a -d 300 --expect "imu/data=200±5%" --max-gap imu/data=0.5
  ```

  最後に「合格」と出ること。結果：2026-12-12、Pixel 7a（Android 13）。10分間で199.99〜200.01Hz、最長の途切れ0.030秒。合格。
  最初は158Hzだった（200Hzを頼むと約237Hzで届き、間引き方の誤りで3つに1つを捨てていた）。直した

- [ ] **姿勢が端末の回転についてくる**

  ```bash
  ros2 launch phone_sensor_bringup phones.launch.py devices:=pixel7a router:=false
  ```

  1. 机に平らに置く：`pixel7a_imu_link` の青（z）が上を向く
  2. 右に傾ける、手前に起こす、その場で回す：軸が同じ向きに、遅れずに動く
  3. 画面の上（緑、y）を北に向ける：緑がrvizのy軸（北）を向く。磁気が乱れている場所ではずれる

  置いたままで分かること（1と、3の軸の約束）は、数字で確かめられる。
  `ros2 run phone_sensor_bringup attitude -n /phone/pixel7a --adb <端末番号>`（acceptance.pyの `orientation`）。
  2026-12-12、Pixel 7a（画面を上にして机に置いた）：姿勢で回した加速度と真上の差0.0度、Androidの回転ベクトルとの差0.003。合格。
  磁北との差は−55度だったが、机の上の磁気が118µT（地磁気は約46µT）で、端末も方位の精度を±90度と出していた。
  分かったこと：アプリの姿勢はAndroidの回転ベクトルどおり。PCの近くでは方位が当てにならないので、
  方位の分散にその精度を入れるようにした（topics.md）。2と、3を磁気の乱れていない場所で見るのは、人が行う。

  結果：

- [ ] **画面を消して10分たっても途切れない**（エミュレータでは、Dozeに入れて確認済み）。
  電源ボタンで画面を消し、USBを抜いてWi-Fiでつないだ状態で、上のmeasureを `-d 600 --max-gap imu/data=1` にして実行する。結果：2026-12-12、Pixel 7a（Android 13）。
  USBをつないだまま、`dumpsys battery unplug` で電池で動いている扱いにし、画面を消して `dumpsys deviceidle force-idle` で
  Dozeに入れた10分間、imu/dataは200.01Hz、最長の途切れ0.030秒、カメラも14.86Hzのまま。合格。
  端末を登録済みのWi-Fiがなく、USBを抜いた状態は試せていない

- [ ] **画面を消したときの遅延**：Android 14からは、画面が消えている間のWi-Fiの省電力をアプリから止められない。
  ルータにはWi-Fiでつなぎ、画面を点けたときと消したときで、measureの遅延を比べる。USBもつないだまま `--adb <端末番号>` を付けると、
  アプリの時刻合わせをadbで確かめた差（「時刻合わせの確認」の行）も出る。画面を消すとWi-Fiの省電力で帰りの向きだけが遅れ、
  時刻合わせがずれることがあるので、その差も比べる。
  大きく増えて困るなら、画面を点けたまま使う。結果：

- [ ] **GNSS**：屋外に5分置き、`ros2 topic echo --once /phone/pixel7a/gnss/fix` の緯度と経度が地図と合う。
  歩くと `gnss/vel` の `x`（東）と `y`（北）が進む向きと合う。結果：
