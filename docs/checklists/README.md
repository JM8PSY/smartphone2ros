# 実機での確認

自動のテストとエミュレータで確かめられなかったことを、フェーズごとに並べてある。
終わったら、結果の欄に日付と値を書いて `[x]` にする。

## 共通の準備

1. スマホをUSBでつなぎ、画面に出る「USBデバッグを許可しますか？」で許可を押す。`adb devices` に `device` と出ればよい
2. ルータを起動する

   ```bash
   ros2 launch phone_sensor_bringup router.launch.py
   ```

3. アプリを入れて動かす。`--usb` はadb経由でPCのルータにつなぐ（LANの設定が要らない）

   ```bash
   (cd android && ./gradlew :app:assembleDebug)
   python3 tools/device/phonectl.py install
   python3 tools/device/phonectl.py start --usb --set deviceName=pixel7a
   ```

`phonectl.py start` は、書いた項目だけを変えて始め直す（動いていれば、止めてから）。
`phonectl.py --serial` と `measure --adb` は、端末が複数あるときに番号（`adb devices` の左の列）で選ぶ。
Git Bashでは、`/phone/...` のような引数がWindowsのパスに書き換えられるので、`MSYS_NO_PATHCONV=1` を付けて実行する。
Windowsでは、`python3` を `python` に、`ros2 ...` を `pixi run --manifest-path tools/ros-env/pixi.toml tools\ros-env\ws.bat ros2 ...` と読み替える。
