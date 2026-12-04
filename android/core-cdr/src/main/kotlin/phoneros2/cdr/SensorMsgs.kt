package phoneros2.cdr

class Imu(
    val header: Header,
    val orientation: Quaternion,
    val orientationCovariance: DoubleArray,
    val angularVelocity: Vector3,
    val angularVelocityCovariance: DoubleArray,
    val linearAcceleration: Vector3,
    val linearAccelerationCovariance: DoubleArray,
) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        orientation.write(w)
        w.float64Array(orientationCovariance, 9)
        angularVelocity.write(w)
        w.float64Array(angularVelocityCovariance, 9)
        linearAcceleration.write(w)
        w.float64Array(linearAccelerationCovariance, 9)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/Imu", TypeHashes.SENSOR_MSGS_IMU)
    }
}

class NavSatFix(
    val header: Header,
    val status: Int,
    val service: Int,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double,
    val positionCovariance: DoubleArray,
    val positionCovarianceType: Int,
) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        w.int8(status)
        w.uint16(service)
        w.float64(latitude)
        w.float64(longitude)
        w.float64(altitude)
        w.float64Array(positionCovariance, 9)
        w.uint8(positionCovarianceType)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/NavSatFix", TypeHashes.SENSOR_MSGS_NAV_SAT_FIX)
    }
}

class CompressedImage(val header: Header, val format: String, val data: ByteArray) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = data.size + 256
    override fun write(w: CdrWriter) {
        header.write(w)
        w.string(format)
        w.byteSequence(data)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/CompressedImage", TypeHashes.SENSOR_MSGS_COMPRESSED_IMAGE)
    }
}
