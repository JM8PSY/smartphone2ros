# BLEのアドバタイズを出している機器1台

int8 TX_POWER_UNKNOWN=127

builtin_interfaces/Time last_seen  # 最後に受信した時刻
string address                     # 例 12:34:56:78:9A:BC。多くの機器は、時々ランダムに変える
string name                        # 名乗っていなければ空
int16 rssi                         # 受信強度 [dBm]
int8 tx_power                      # 送信強度 [dBm]。分からなければTX_POWER_UNKNOWN
uint8[] advertisement              # アドバタイズの中身そのまま（iBeaconなどの解析に使う）
