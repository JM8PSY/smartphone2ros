# リリースの手順

APKをGitHubのリリースに置くための手順。`.github/workflows/release.yml` が、`v` で始まるタグを
push したときに、テストを通して署名済みAPKを作り、リリースに添える。

## 1. 署名の鍵を作る（最初の1回だけ）

Androidは、APKの署名が前の版と同じでないと、上書きで更新できない。**この鍵を失うと、
すでに入れてもらったアプリを更新できなくなる**（利用者が一度アンインストールしないといけない）。
作ったら、リポジトリとは別の場所に必ず控えておくこと。

```bash
keytool -genkeypair -v \
  -keystore release.jks -alias phone-ros2-sensor \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=phone-ros2-sensor, O=<自分や所属>, C=JP"
```

`-validity 10000`（約27年）にしておく。証明書が切れると、それ以降の版を出せなくなる。

> [!CAUTION]
> `release.jks` をリポジトリに入れないこと。`.gitignore` に `*.jks` と `*.keystore` を入れてある。

## 2. GitHubに鍵を登録する（最初の1回だけ）

リポジトリの Settings → Secrets and variables → Actions で、次の4つを登録する。

| Secret | 中身 |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | `release.jks` をbase64にしたもの |
| `RELEASE_KEYSTORE_PASSWORD` | keystoreのパスワード |
| `RELEASE_KEY_ALIAS` | 鍵の別名（上の例では `phone-ros2-sensor`） |
| `RELEASE_KEY_PASSWORD` | 鍵のパスワード |

base64にするには：

```bash
base64 -w0 release.jks > release.jks.base64   # Linux
certutil -encodehex -f release.jks release.jks.base64 0x40000001   # Windows
```

登録したら `release.jks.base64` は消す。

## 3. 出す

```bash
# android/app/build.gradle.kts の versionName は、タグから渡すので触らなくてよい
git tag v0.2.0
git push origin v0.2.0
```

ワークフローが、

1. タグ（`v0.2.0`）からバージョンを決める。`versionCode` は `major*10000 + minor*100 + patch`
   （`0.2.0` → `200`）にするので、版を上げれば必ず増える
2. 鍵のsecretが無ければ**そこで止まる**（デバッグ用の鍵で署名したAPKを配らないため）
3. golden payloadとの照合と単体テストを通す
4. `assembleRelease` でAPKを作り、`CN=Android Debug` で署名されていないことを確かめる
5. `phone-ros2-sensor-0.2.0.apk` と `SHA256SUMS.txt` をリリースに添える

鍵を試すだけなら、Actionsの画面から `Release` を `workflow_dispatch` で動かす。
成果物はArtifactsに付くが、リリースは作られない。

## 手元でリリースビルドを作る

鍵を環境変数で渡す。渡さなければ、どの環境にもあるデバッグ用の鍵で署名される
（手元で試すためのもので、**配ってはいけない**）。

```bash
cd android
PHONE_ROS2_KEYSTORE=/path/to/release.jks \
PHONE_ROS2_KEYSTORE_PASSWORD=... \
PHONE_ROS2_KEY_ALIAS=phone-ros2-sensor \
PHONE_ROS2_KEY_PASSWORD=... \
PHONE_ROS2_VERSION_NAME=0.2.0 PHONE_ROS2_VERSION_CODE=200 \
  ./gradlew :app:assembleRelease

# どの鍵で署名されたか確かめる
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

## 出す前に見ること

- [ ] `docs/protocol-notes.md` に書いたzenohのバージョンが、同梱の `zenoh-kotlin-android` と合っているか
- [ ] 実機で `tools/device/acceptance.py` が通るか（[checklists/](checklists/README.md#自動で確かめられる分)）
- [ ] READMEの「Supported devices」に、確かめた端末とAndroidのバージョンを書き足したか
- [ ] 前の版からの変更に、設定項目（`docs/topics.ja.md` の表）の変更が含まれていないか。
      含まれているなら、リリースノートに移行の手順を書く

## APKについて

- 大きさは約58MB。`zenoh-kotlin-android` のネイティブライブラリを `arm64-v8a` と `x86_64`
  （実機とエミュレータ）の両方入れているため。どちらでもそのまま入る
- `minSdk 33`（Android 13以降）。`zenoh-kotlin-android` が使う `java.lang.ref.Cleaner` が
  API 33からのため（`docs/protocol-notes.md` 1章）
- Google Playには出していない。`adb install -r <apk>` か、端末側で「提供元不明のアプリ」を許可して入れる
