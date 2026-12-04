# 衛星1つの、1つの信号の測定値。項目の意味は、Androidのandroid.location.GnssMeasurementと同じ

uint8 constellation                              # ConstellationType（1=GPS 3=GLONASS 4=QZSS 5=BEIDOU 6=GALILEO）
int32 svid
uint32 state                                     # STATE_*のビット和。疑似距離を使ってよいかの判断に要る
int64 received_sv_time_ns
int64 received_sv_time_uncertainty_ns
float64 time_offset_ns
float64 cn0_dbhz
float64 pseudorange_rate_mps
float64 pseudorange_rate_uncertainty_mps
uint32 accumulated_delta_range_state             # ADR_STATE_*のビット和。搬送波位相を使ってよいかの判断に要る
float64 accumulated_delta_range_m
float64 accumulated_delta_range_uncertainty_m
float64 carrier_frequency_hz                     # 分からなければNaN
uint8 multipath_indicator
