package phoneros2.cdr

// 独自のメッセージ。定義は ros2_ws/src/phone_sensor_msgs にある。

/** [txPower]が分からなければ[TX_POWER_UNKNOWN]。 */
class BleDevice(
    val lastSeen: Time, val address: String, val name: String, val rssi: Int, val txPower: Int, val advertisement: ByteArray,
) {
    fun write(w: CdrWriter) {
        lastSeen.write(w)
        w.string(address)
        w.string(name)
        w.int16(rssi)
        w.int8(txPower)
        w.byteSequence(advertisement)
    }

    companion object {
        const val TX_POWER_UNKNOWN = 127
    }
}

class BleScan(val header: Header, val devices: List<BleDevice>) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = 4096
    override fun write(w: CdrWriter) {
        header.write(w)
        w.sequence(devices) { it.write(this) }
    }

    companion object {
        val TYPE = RosType("phone_sensor_msgs/msg/BleScan", TypeHashes.PHONE_SENSOR_MSGS_BLE_SCAN)
    }
}

/** [frequency]はMHz。 */
class WifiAccessPoint(val lastSeen: Time, val ssid: String, val bssid: String, val rssi: Int, val frequency: Int) {
    fun write(w: CdrWriter) {
        lastSeen.write(w)
        w.string(ssid)
        w.string(bssid)
        w.int16(rssi)
        w.uint16(frequency)
    }
}

class WifiScan(val header: Header, val accessPoints: List<WifiAccessPoint>) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = 4096
    override fun write(w: CdrWriter) {
        header.write(w)
        w.sequence(accessPoints) { it.write(this) }
    }

    companion object {
        val TYPE = RosType("phone_sensor_msgs/msg/WifiScan", TypeHashes.PHONE_SENSOR_MSGS_WIFI_SCAN)
    }
}

/** android.location.GnssMeasurementと紛れないように名前を変えてある。 */
class GnssMeasurementMsg(
    val constellation: Int,
    val svid: Int,
    val state: Int,
    val receivedSvTimeNs: Long,
    val receivedSvTimeUncertaintyNs: Long,
    val timeOffsetNs: Double,
    val cn0DbHz: Double,
    val pseudorangeRateMps: Double,
    val pseudorangeRateUncertaintyMps: Double,
    val accumulatedDeltaRangeState: Int,
    val accumulatedDeltaRangeM: Double,
    val accumulatedDeltaRangeUncertaintyM: Double,
    val carrierFrequencyHz: Double,
    val multipathIndicator: Int,
) {
    fun write(w: CdrWriter) {
        w.uint8(constellation)
        w.int32(svid)
        w.uint32(state.toLong())
        w.int64(receivedSvTimeNs)
        w.int64(receivedSvTimeUncertaintyNs)
        w.float64(timeOffsetNs)
        w.float64(cn0DbHz)
        w.float64(pseudorangeRateMps)
        w.float64(pseudorangeRateUncertaintyMps)
        w.uint32(accumulatedDeltaRangeState.toLong())
        w.float64(accumulatedDeltaRangeM)
        w.float64(accumulatedDeltaRangeUncertaintyM)
        w.float64(carrierFrequencyHz)
        w.uint8(multipathIndicator)
    }
}

class GnssRaw(
    val header: Header,
    val timeNs: Long,
    val fullBiasNs: Long,
    val biasNs: Double,
    val driftNsps: Double,
    val hardwareClockDiscontinuityCount: Int,
    val measurements: List<GnssMeasurementMsg>,
) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = 8192
    override fun write(w: CdrWriter) {
        header.write(w)
        w.int64(timeNs)
        w.int64(fullBiasNs)
        w.float64(biasNs)
        w.float64(driftNsps)
        w.uint32(hardwareClockDiscontinuityCount.toLong())
        w.sequence(measurements) { it.write(this) }
    }

    companion object {
        val TYPE = RosType("phone_sensor_msgs/msg/GnssRaw", TypeHashes.PHONE_SENSOR_MSGS_GNSS_RAW)
    }
}
