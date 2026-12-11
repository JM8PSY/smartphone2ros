# rmw_zenohの通信仕様（実測メモ）

Phase 0で、本物の `rmw_zenoh_cpp` ノードをキャプチャして確かめた内容をまとめる。
実例は `android/core-cdr/src/test/resources/golden/` にある。

各項目の根拠を次の印で示す。

- **［実測］** キャプチャで確かめた
- **［ソース］** rmw_zenoh 0.2.13のソースを読んだだけで、キャプチャでは確かめていない

## 1. バージョン

| もの | バージョン | 備考 |
|---|---|---|
| `rmw_zenoh_cpp` | 0.2.13 | 測定環境（RoboStack）とUbuntu 24.04のapt版で同じ |
| `fastcdr` | 2.2.8 | 同上 |
| `sensor_msgs`、`std_msgs` | 5.3.8 | 同上 |
| zenoh（apt版に同梱） | 1.10.1＋修正 | `zenoh_cpp_vendor` がコミットを固定している［ソース］ |
| zenoh（測定環境のlibzenohc） | 1.10.2 | |
| Pythonの `eclipse-zenoh` | 1.10.2 | `tools/ros-env/pixi.toml` で固定 |
| **`org.eclipse.zenoh:zenoh-kotlin-android`** | **1.10.2に決定** | メジャー・マイナーをPC側の1.10に合わせた |

`zenoh-kotlin-android` 1.10.2について、配布物を見て確かめたこと（動作はPhase 1で確かめた）：

- 配布物のminSdkは30だが、**実際にはAndroid 13（API 33）が要る**。API 31のエミュレータでは、接続した瞬間に
  `java.lang.ref.Cleaner` が見つからずに落ちた（Cleanerは、Androidではこのバージョンから入ったクラス）。アプリのminSdkは33にした
- arm64-v8aとx86_64のネイティブライブラリが入っている
- `liveliness().declareToken`、`Publisher.put(payload, encoding, attachment)`、`declareAdvancedPublisher` がある

## 2. 接続

- スマホはZenohの**clientモード**でルータ（tcp/7447）につなげばよい［実測：clientモードの偽スマホで確認。8章］
- PCのルータは `rmw_zenohd`。待ち受けは環境変数 `ZENOH_CONFIG_OVERRIDE` で変えられる［実測］

## 3. データのキー ［実測］

```
<domain_id>/<トピック名（先頭の/を除く）>/<型名>/<型ハッシュ>
```

例：

```
0/phone/pixel7a/imu/data/sensor_msgs::msg::dds_::Imu_/RIHS01_7d9a00ff131080897a5ec7e26e315954b8eae3353c3f995c55faf71574000b5b
```

- トピック名の中の `/` はそのまま（livelinessと違い、`%` に置き換えない）
- 型名は `<パッケージ>::msg::dds_::<型>_`
- 型ハッシュは `share/<パッケージ>/msg/<型>.json` の `type_hashes` のうち、`type_name` が自分の型のもの。
  同じ配列に、入れ子になっている型のハッシュも並んでいるので注意

## 4. liveliness token ［実測］

ペイロードもattachmentも空で、キーだけに意味がある。

ノード（9要素）：

```
@ros2_lv/<domain_id>/<session_id>/<node_id>/<node_id>/NN/<enclave>/<namespace>/<node_name>
@ros2_lv/0/10f8c60bb93880b5fe6d48908d8d80c2/0/0/NN/%/%phone%pixel7a/phone_sensor_node
```

Publisher（MP）とSubscription（MS）（13要素）：

```
@ros2_lv/<domain_id>/<session_id>/<node_id>/<entity_id>/<MP|MS>/<enclave>/<namespace>/<node_name>/<トピック名>/<型名>/<型ハッシュ>/<qos>
@ros2_lv/0/10f8c60bb93880b5fe6d48908d8d80c2/0/5/MP/%/%phone%pixel7a/phone_sensor_node/%phone%pixel7a%imu%data/sensor_msgs::msg::dds_::Imu_/RIHS01_7d9a…0b5b/2::,5:,:,:,,
```

- `session_id` はZenohのセッションID（ZID）の文字列表現。**先頭のゼロが詰められるので、32桁とは限らない**
  （31桁のZIDでもROS 2側に正しく認識された）。桁をそろえず、ライブラリの `toString()` をそのまま使う
- `node_id` と `entity_id` は10進数。本物のノードはセッション内で1つの通し番号を使い、ノード自身は0だった。
  連番である必要はない（ノード42、Publisher 977でも正しく認識された）。同じセッションの中で重ならないように振る
- enclaveは既定で `%`（`/` を置き換えたもの）
- 名前空間とトピック名の `/` は `%` に置き換える。先頭の `/` も `%` になる。
  ルート名前空間は `%`。ノード名には `/` が付かない
- tokenを取り消す、セッションを閉じる、プロセスを強制終了する、のどれでも `ros2 node list` から消える
  （後の2つは、約1秒後の確認で消えていた）。ネットワークが切れた場合に消えるまでの時間は測っていない

### QoS文字列 ［実測］

```
<信頼性>:<耐久性>:<履歴>,<深さ>:<deadline秒>,<deadlineナノ秒>:<lifespan秒>,<lifespanナノ秒>:<liveliness>,<lease秒>,<leaseナノ秒>
```

**rmw_zenohの既定値と同じ項目は空にする。** 既定値は、RELIABLE、VOLATILE、KEEP_LAST、深さ42、期限はすべて無限［ソース］。
lifespanの位置は `/rosout` の `:1:,1000:,:10,0:,,`（10秒）で確かめた。deadlineとlivelinessの位置は［ソース］（値が入った例を取っていない）。

| QoS | 文字列 | キャプチャ元 |
|---|---|---|
| 既定（深さ10） | `::,10:,:,:,,` | golden `string`、`header` |
| SensorData（BEST_EFFORT、深さ5） | `2::,5:,:,:,,` | golden `imu`、`nav_sat_fix`、`compressed_image` |
| `/tf_static` 用（RELIABLE、TRANSIENT_LOCAL、深さ1） | `:1:,1:,:,:,,` | golden `tf_static` |
| demo_nodes_cppのtalker（深さ7） | `::,7:,:,:,,` | golden `talker_string` |

スマホが使うのは上の3種類なので、Kotlin側はこの文字列を定数で持てば足りる。

## 5. attachment ［実測］

publishごとに付ける。長さは必ず33バイト。

| 位置 | 長さ | 内容 |
|---|---|---|
| 0 | 8 | シーケンス番号（int64、LE）。Publisherごとに1から始まり、1ずつ増える |
| 8 | 8 | 送信時刻（int64、LE）。UNIXエポックからのナノ秒。`header.stamp` とは別物 |
| 16 | 1 | GIDの長さ。必ず `0x10` |
| 17 | 16 | GID |

例（talkerの1通目）：`0100000000000000 0c6fbf41b819ee18 10 bf7592771e0958b7cf738733eeddf848`

### GIDの作り方 ［実測］

**自分のMP tokenのキー文字列全体（UTF-8）をXXH3-128（シード0）でハッシュし、下位64bit、上位64bitの順に、それぞれリトルエンディアンで並べた16バイト。**

- PLAN.mdにはGIDの作り方が書かれていなかった。ソースで見つけ、キャプチャした全サンプルで一致を確かめた
- XXH3はデータの長さで計算方法が変わる（129〜240バイトと241バイト以上など）。
  スマホのtokenは両方にまたがるので、Kotlin側は両方に対応させる。goldenにも両方が入っている
- xxhashの標準的な表記（ビッグエンディアンの16進）とはバイト順が逆になる

## 6. ペイロード（CDR）［実測］

- 先頭4バイトは `00 01 00 00`（CDR、リトルエンディアン）
- アラインメントは**この4バイトの直後を0として**数える。型のサイズ（1、2、4、8）に合わせる
- 文字列：長さ（uint32、**終端のNULを含む**）＋UTF-8のバイト列＋`00`
- 可変長配列：要素数（uint32）＋要素。固定長配列（共分散の `float64[9]` など）に要素数は付かない
- 入れ子の構造体に区切りはなく、中身がそのまま続く。末尾にも詰め物は付かない
- Zenohのタイムスタンプ（attachmentの送信時刻とは別）は、本物のノードは自分で付けている。
  スマホでは付けなくてよい。付ける設定をしていない偽スマホでも、`/tf_static` を含めて受信できた
- Zenoh側の属性：encodingは `zenoh/bytes`、congestion controlはDROP、priorityはDATA、expressはfalse

### パディングの中身は不定 ［実測］

**本物のrmw_zenohは、アラインメントの詰め物を初期化しない。** 同じImuを送り続けても、`frame_id` の後の3バイトは
`6f6e65`、`6c696e`、`000000` のように毎回変わった。受信側はこの部分を読み飛ばす。

詰め物の位置は `frame_id` の長さで変わる。goldenは、2、4、8バイトのアラインメントがすべて1回以上出るように値を選んである。

そのためgoldenの `payload` は、**パディングだけをゼロに揃えてある**（それ以外はキャプチャしたまま）。
揃えた位置は `padding` にペイロード先頭からの位置で書いてある。
Kotlin側はパディングをゼロで埋めれば、goldenとバイト単位で一致する。

## 7. Zenohの宣言方法

- 信頼性はPublisherの宣言時に、QoSに合わせてRELIABLEかBEST_EFFORTを指定する［ソース］
- congestion controlは、RELIABLEかつKEEP_ALLのときだけBLOCKになる。スマホはKEEP_ALLを使わないので、常にDROPでよい［ソース］
- **TRANSIENT_LOCAL（`/tf_static`）は、通常のPublisherでは動かない。AdvancedPublisherが要る（Phase 3）**［実測］
  - 設定は、cache（最大数はQoSの深さ）、publisher detection、sample miss detection（sporadic heartbeat、**500ミリ秒**）［ソース］。
    zenoh-kotlinの `SporadicHeartbeat` の既定値は0なので、500を明示する
  - 送信を1回だけにして後から購読したところ、AdvancedPublisherでは届き、通常のPublisherでは届かなかった
  - `<データのキー>/@adv/pub/<ZID>/<番号>/_` というtokenが増えるが、これはZenohが自動で出す。自分で作る必要はない
- `@` で始まる要素は `**` に一致しない。`@ros2_lv/**` や `**/@adv/**` は個別に購読する

## 8. 仕様メモの検証

1. **golden**：メッセージの値から独立に組んだCDRと、バイト単位で一致する（`tools/sniff/tests/test_golden.py`）。
   GID、データのキー、tokenの間にも矛盾がない
2. **偽スマホ**：ROSを使わず、この文書の内容だけで組んだPythonのZenohクライアントを、IPv4のclientモードでルータにつないだ。
   本物の `ros2` コマンドで次のことを確かめた（使い捨てのスクリプトなので、リポジトリには入れていない）
   - `ros2 node list` に `/phone/pixel7a/phone_sensor_node` が出て、終了すると消える
   - `ros2 topic list -t` の型と、`ros2 topic info -v` の型ハッシュとQoSが正しい
   - `ros2 topic echo` で、String（日本語）、Imu、NavSatFix、CompressedImage、`/tf_static` が読める

3. **Kotlinの実装**（Phase 1）：`tools/interop` が、`core-ros` を使う偽スマホを本物のルータとrclpyにつなぎ、値、200Hzの送信、
   `/tf_static`、ノードが消えること、ルータ再起動後の復帰を自動で確かめる。同じ実装のアプリを、Android 15のエミュレータでも確かめた

まだ確かめていないこと：実機、IPv4のLAN越しの接続、Ubuntu上のROS 2との通信。

## 9. 測定環境と注意点

CLAUDE.mdの前提はUbuntu 24.04だが、Phase 0はWindows 11で行った（このPCではWSLが壊れていて使えなかった）。
RoboStackのwin-64版ROS 2 Jazzyを、pixiで `tools/ros-env` に入れている。

```bash
# リポジトリの直下で、Git Bashから実行する。pixiはPATHに入れていない
rosenv() { ~/.pixi/bin/pixi.exe run --manifest-path tools/ros-env/pixi.toml "$@"; }

rosenv python tools/sniff/sniff.py --out capture.jsonl   # ダンプ（ルータは別に起動しておく）
rosenv python tools/sniff/capture_golden.py              # goldenの作り直し（ルータも自動で起動する）
rosenv python tools/typehash/generate.py                 # TypeHashes.ktの生成
rosenv python -m pytest                                  # tools/ のテスト
rosenv python -m pytest tools/interop                    # Kotlinの実装と本物のROS 2の照合（JAVA_HOMEが要る）
```

Ubuntuでは、ROS 2の環境を読み込み、`python3 -m venv --system-site-packages` で作った仮想環境に
`eclipse-zenoh==1.10.2`、`xxhash`、`pytest` を入れれば、同じスクリプトが動く想定（未確認）。

ツールの既知の制限：

- `capture_golden.py` の「ルータがすでに動いていないか」の確認はIPv4だけを見る。Windowsで既定の（IPv6だけの）ルータが動いていても気づかない
- `capture_golden.py` はlistenerの起動を確認しない。起動に失敗すると `listener_subscription.txt` が空になる
- goldenの種類を増やすときは、`golden_node.py` の `MESSAGES`、`capture_golden.py` の `CASES`、Kotlinの `GoldenTest` に足す。
  `capture_golden.py <名前>` とすれば、その分だけを取れる

この環境だけの問題：

- **既定のルータはIPv4の接続を受けない。** 既定の待ち受け `tcp/[::]:7447` が、WindowsではIPv6専用になる。
  スマホからIPv4でつなぐには、次のように起動する（LANに公開されるので、信頼できるネットワークでだけ使う）

  ```bash
  ZENOH_CONFIG_OVERRIDE='listen/endpoints=["tcp/[::]:7447","tcp/0.0.0.0:7447"]' rosenv ros2 run rmw_zenoh_cpp rmw_zenohd
  ```

  この起動方法で、PC自身からはIPv4とIPv6の両方でつながることを確かめた。LAN上の別の機器からは未確認で、
  Windowsファイアウォールの許可が要る可能性がある
- **rclpyは、トピック名やサービス名が48文字以上だとクラッシュする。** Fast DDSでも起きるので、rmw_zenohの問題ではない。
  C++のノードでは起きない。PLAN.mdの既定の名前（最長42文字）なら収まる。
  2026-12-12に実機で確かめた：アプリの最長のトピックは `/phone/<端末名>/camera/image_raw/compressed`（35＋端末名の文字数）。
  これが47文字（端末名12文字）なら `ros2 topic list` は3回とも正常、48文字で3回に1回、50文字で3回に2回、何も出さずに異常終了した。
  `ros2 node list` はノード名しか扱わないので、端末名が35文字でも落ちない。Windowsでは、端末名を12文字以内にする
- **`ros2 daemon` が動いていると、ほかのrclpyのグラフの問い合わせが落ちる（`--no-daemon` を付けても）。**
  デーモンもノードで、その名前（`_ros2cli_daemon_<domain_id>_<ID>`）から作るサービス名が長いためと思われる。
  デーモンありで `ros2 node list --no-daemon` が6回中4回異常終了し（アプリを止めていても6回中1回）、止めると0回になった。
  `--no-daemon` を付けずに `ros2 topic list` などを実行すると起動するので、動いていたら `ros2 daemon stop` で止める
- **rclpyのノードは、`--params-file` を渡すと、どんな内容でも起動時に落ちる。** C++のノードは正常。
  launchの `Node(parameters=...)` は内部でこれを使うので、rclpyのノードには `ros_arguments=["-p", "名前:=値"]` で渡す
- `ros2` コマンドは `--no-daemon` を付けて使う。デーモンが起動すると、出力をつないだ親プロセスが終わらなくなることがある

## 10. ルータが付ける時刻（timestamping）［実測］

アプリは、メッセージの時刻をルータ（PC）の時計に合わせる（`core-ros` の `RouterClockSync`）。その根拠。
2026-12-12に、Windowsの `rmw_zenohd`（Jazzy、0.2.13）と、Pythonの `eclipse-zenoh` 1.10.2、Kotlinの `zenoh-kotlin` 1.10.2で確かめた。

- rmw_zenohdの既定の設定（`DEFAULT_RMW_ZENOH_ROUTER_CONFIG.json5`）は `timestamping: { enabled: { router: true, peer: true, client: true } }`。
  clientのセッション（時刻を付けない設定）から送ったデータには、ルータが自分の時計で時刻を付けて、ほかのセッションに配る
- 付いた時刻の `id` はルータのZID。値はNTP64で、上位32ビットが **UNIXエポック**（1900年ではない）からの秒、下位32ビットが秒の端数。
  例：`7718093291304720576` は 1797008628.795秒
- 同じセッションの中の購読者には、ルータを通らずに届くので、時刻が付かない（`timestamp` が空）。ルータは、送ってきたセッションに送り返さない
- 管理用のキー（`@/<zid>/router/**`）への問い合わせの返事にも、時刻は付かない
- ルータの時計はハイブリッド論理時計（uhlc）。時刻の付いたデータが、ルータの時計より少し先（0.5秒まで）の時刻で届くと、
  ルータの時計はそこまで進み、実際の時刻が追いつくまで、その値に1ずつ足した時刻を付ける。2秒先のものは受け付けず、時計も動かない。
  Pythonで0.3秒先の時刻を付けて送った直後、ルータの付ける時刻はPCより249ms進み、1秒後には戻った
- 実際の時刻から付けた時刻は、NTP64の下位4ビットが0になる（例：下位8ビットが160、224、80、0、192）。
  引っ張られている間は1ずつ増える値になる（254、255、0、1、2）。アプリはこれで、引っ張られた時刻を見分けて捨てる

このため、アプリは同じルータに2本目の小さなセッションを開き、そこから送った印（キー `phoneros2/clock/<1本目のZID>`、
8バイトの連番）を1本目で受ける。1本目の送り側は画像などで混むので、空いている2本目から送る（混んだ向きの遅れは、そのまま時刻のずれになる）。
送った時刻と受けた時刻の真ん中を、ルータの時刻と比べる。往復の短いものほど正確なので、10秒ごとに8回送り、一番往復の短いものを使う
（NTPと同じ考え方）。ROSのキーは先頭がdomain_idの数字なので、重ならない。

付いた時刻のIDが、アプリの2本のセッションのどちらかのZIDなら、送った側が自分の時計で付けたものなので使わない。
ルータのZIDと比べることはしない。rmw_zenohdの設定はZIDを決めておらず、起動し直すたびに変わる。
アプリのセッションは、10秒以内なら同じまま、起動し直したルータにつなぎ直す。

次の回は使わない。ただし3回続いたら、それが今の状態だとして使う：

- 一番短い往復が、直近30回（5分）の最短の2倍＋5msを超える。回線が混んで、片方の向きだけ遅れていることが多い。
  続くなら経路が変わったので、その回からを比べる相手にする。つないだときの最初の1回も、比べる相手にする
  （画像を送り始めると往復は長くなるが、それが3回続けば、その長さを比べる相手にし直す）
- 引っ張られた時刻（下位4ビットが0でない）が1つでもある。引っ張られている間も16回に1回は下位4ビットが0になるので、
  見分けられるのは回ごと。続くなら、時計の進んだ機器がずっとデータを送っていて、ルータの時計はその分だけ進んだままになっている。
  ROS 2のノード（peerやclient）も自分の時計で時刻を付けて送るので、時計の合っていないPCがあると、こうなる

つないだときの最初の1回は、使える値が出るまで、2秒の間、続けて測り直す。往復を開けなかったときは、10秒ごとに開き直す。
1回の中で2つ続けて返事がなければ、その回はやめる。答えていた往復が3回続けて答えなくなったら、閉じて開き直す
（1本目のセッションだけがつなぎ直し、2本目がつなぎ直せなかったとき）。一度も答えない往復は、開き直さない。

使う時刻は、端末の時計からルータの時計に切り替えるとき、それが最初につなぐ途中（データを出し始める前）に測ったものなら、すぐに合わせる。
そこで測れず、端末の時計で出し始めた後なら（つなぎ直したときを含む）、100msを超えるずれだけすぐに合わせる
（それより小さければ、時刻が戻らないように寄せる）。つなぐ途中でノードを作れずに失敗した回も、つないだ回として数える
（データを出していないので、次の回にすぐ合わせてもよいが、まれなので区別しない。そのときは最初の数秒、最大100msずれる）。
その後は、1秒を超える変化でなければ、1秒に10msずつ寄せる。

確かめた精度：

| 経路 | 往復 | PCの時計との差 |
|---|---|---|
| 同じPC（`tools/interop` のDesktopPhone） | 0.2〜0.3ms | 1ms未満（PCの時計の読みがミリ秒単位なので、それ以上は測れない） |
| Pixel 7a、USB（adb reverse） | 1〜2ms | adbで測った差（誤差±17ms）と、その誤差の範囲で一致 |

ルータが時刻を付けない設定のときは、印が戻ってこない。アプリは2秒で諦めて端末の時計を使い、その後も10秒ごとに試す
（`/diagnostics` の `clock` が警告になる）。
