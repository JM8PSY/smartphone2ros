# 実機での確認

自動のテストとエミュレータで確かめられなかったことを、フェーズごとに並べてある。
終わったら、結果の欄に日付と値を書いて `[x]` にする。

フェーズの分とは別に、[vr.md](vr.md)（Meta QuestでVRパネルを見る）がある。
こちらはROS 2もルータも使わずに確かめられる。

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
Windowsでは `ros2` に `--no-daemon` を付け、デーモンが動いていたら `ros2 daemon stop` で止める。デーモンがいると、
ほかの `ros2` コマンドやmeasureが何も出さずに落ちることがある。端末名は12文字以内（名前空間を決めるなら19文字以内）にする
（docs/protocol-notes.mdの9章）。

## 自動で確かめられる分

各フェーズのうち、人の目や耳が要らないもの（レート、置いたままの姿勢、時刻がPCの時計に合っていること、PCからの命令、
ノードの出入り、権限を拒否したとき、再起動したときの自動起動）は、まとめて確かめられる。上の準備をしてから、ROS 2の環境で実行する（adbにPATHを通しておく）。

```bash
python3 tools/device/acceptance.py --serial <端末番号>
```

アプリの設定のうち、端末名、`clockFromRouter`、カメラのレートを書き換える。2026-12-12にPixel 7a（Android 13）で、すべて合格した。
`autostart` は、そのあとに足した確認で、実機ではまだ通していない（2026-12-17に、アプリの更新（`MY_PACKAGE_REPLACED`）で
画面を消したまま自動で始まること、そのときカメラが`CAMERA_DISABLED`、GNSSの登録が`(inactive)`になること、
アプリを開くと両方が動き出すことは、Pixel 7a（Android 13）で確かめた。再起動そのものはまだ）。

最後の `autostart` は、**端末を再起動する**。画面ロックにPINなどを設定していると、解除するまでアプリが始まらないので、
不合格になる。再起動を避けるなら、`autostart` 以外を並べて指定する。
