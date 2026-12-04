# Wi-Fiのアクセスポイント1つ（BSSIDごと）

builtin_interfaces/Time last_seen  # 最後に受信した時刻
string ssid                        # 隠されていれば空
string bssid                       # 例 12:34:56:78:9a:bc
int16 rssi                         # 受信強度 [dBm]
uint16 frequency                   # 中心周波数（20MHz幅の主チャネル）[MHz]
