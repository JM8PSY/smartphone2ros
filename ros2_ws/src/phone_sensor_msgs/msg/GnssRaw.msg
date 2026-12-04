# GNSSの生の測定値1回分。時計の項目の意味は、Androidのandroid.location.GnssClockと同じ

std_msgs/Header header
int64 time_ns
int64 full_bias_ns                       # 分からなければ0
float64 bias_ns
float64 drift_nsps                       # 分からなければNaN
uint32 hardware_clock_discontinuity_count
GnssMeasurement[] measurements
