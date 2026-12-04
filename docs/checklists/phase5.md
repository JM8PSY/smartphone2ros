# Phase 5：PCからの操作とUSBシリアル

[共通の準備](README.md#共通の準備)をしてから始める。

- [ ] **しゃべる**

  ```bash
  ros2 topic pub --once /phone/pixel7a/cmd/say std_msgs/msg/String "{data: こんにちは}"
  ```

  結果：

- [ ] **振動、ライト、表示**

  ```bash
  ros2 topic pub --once /phone/pixel7a/cmd/vibrate std_msgs/msg/Int32 "{data: 500}"
  ros2 topic pub --once /phone/pixel7a/cmd/torch std_msgs/msg/Bool "{data: true}"
  ros2 topic pub --once /phone/pixel7a/cmd/display std_msgs/msg/String "{data: 充電してください}"
  ```

  カメラの画像を送っている間も、ライトが点くこと。結果：

- [ ] **Arduinoのエコーバック**

  1. Arduinoに次のスケッチを書き込む

     ```cpp
     void setup() { Serial.begin(115200); }
     void loop() { while (Serial.available()) Serial.write(Serial.read()); }
     ```

  2. スマホのUSBポートをArduinoに使うので、スマホとPCはWi-Fiでつなぐ。アプリの設定で「USBシリアルを中継する」をONにして、開始する
  3. USB-OTGアダプタでArduinoをつなぎ、「アクセスを許可しますか？」で許可する
  4. PCで、片方の端末で `ros2 topic echo /phone/pixel7a/serial/rx` を動かし、もう片方で送る

     ```bash
     ros2 topic pub --once /phone/pixel7a/serial/tx std_msgs/msg/UInt8MultiArray "{data: [72, 101, 108, 108, 111]}"
     ```

     同じバイト列が返ってくる（分かれて届くことはある）
  5. ケーブルを抜き、また挿す。もう一度許可すると、送受信が戻る

  結果：
