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

class MagneticField(val header: Header, val magneticField: Vector3, val covariance: DoubleArray) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        magneticField.write(w)
        w.float64Array(covariance, 9)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/MagneticField", TypeHashes.SENSOR_MSGS_MAGNETIC_FIELD)
    }
}

/** [pressure]はパスカル。 */
class FluidPressure(val header: Header, val pressure: Double, val variance: Double) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        w.float64(pressure)
        w.float64(variance)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/FluidPressure", TypeHashes.SENSOR_MSGS_FLUID_PRESSURE)
    }
}

class Illuminance(val header: Header, val lux: Double, val variance: Double) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        w.float64(lux)
        w.float64(variance)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/Illuminance", TypeHashes.SENSOR_MSGS_ILLUMINANCE)
    }
}

class RegionOfInterest(val xOffset: Int, val yOffset: Int, val height: Int, val width: Int, val doRectify: Boolean) {
    fun write(w: CdrWriter) {
        w.uint32(xOffset.toLong())
        w.uint32(yOffset.toLong())
        w.uint32(height.toLong())
        w.uint32(width.toLong())
        w.bool(doRectify)
    }

    companion object {
        /** 切り出していない。 */
        val FULL = RegionOfInterest(0, 0, 0, 0, false)
    }
}

class CameraInfo(
    val header: Header,
    val height: Int,
    val width: Int,
    val distortionModel: String,
    val d: DoubleArray,
    val k: DoubleArray,
    val r: DoubleArray,
    val p: DoubleArray,
    val binningX: Int = 0,
    val binningY: Int = 0,
    val roi: RegionOfInterest = RegionOfInterest.FULL,
) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        w.uint32(height.toLong())
        w.uint32(width.toLong())
        w.string(distortionModel)
        w.float64Sequence(d)
        w.float64Array(k, 9)
        w.float64Array(r, 9)
        w.float64Array(p, 12)
        w.uint32(binningX.toLong())
        w.uint32(binningY.toLong())
        roi.write(w)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/CameraInfo", TypeHashes.SENSOR_MSGS_CAMERA_INFO)
    }
}

/** 圧縮していない画像。深度は`16UC1`（ミリメートル、リトルエンディアン）で送る。 */
class Image(
    val header: Header, val height: Int, val width: Int, val encoding: String, val step: Int, val data: ByteArray,
) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = data.size + 256
    override fun write(w: CdrWriter) {
        header.write(w)
        w.uint32(height.toLong())
        w.uint32(width.toLong())
        w.string(encoding)
        w.uint8(0) // is_bigendian
        w.uint32(step.toLong())
        w.byteSequence(data)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/Image", TypeHashes.SENSOR_MSGS_IMAGE)
    }
}

/** 測れない値はNaNにする。[status]、[health]、[technology]は、msgのPOWER_SUPPLY_*定数。 */
class BatteryState(
    val header: Header,
    val voltage: Float,
    val temperature: Float,
    val current: Float,
    val charge: Float,
    val capacity: Float,
    val designCapacity: Float,
    val percentage: Float,
    val status: Int,
    val health: Int,
    val technology: Int,
    val present: Boolean,
    val cellVoltage: FloatArray = floatArrayOf(),
    val cellTemperature: FloatArray = floatArrayOf(),
    val location: String = "",
    val serialNumber: String = "",
) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        w.float32(voltage)
        w.float32(temperature)
        w.float32(current)
        w.float32(charge)
        w.float32(capacity)
        w.float32(designCapacity)
        w.float32(percentage)
        w.uint8(status)
        w.uint8(health)
        w.uint8(technology)
        w.bool(present)
        w.float32Sequence(cellVoltage)
        w.float32Sequence(cellTemperature)
        w.string(location)
        w.string(serialNumber)
    }

    companion object {
        val TYPE = RosType("sensor_msgs/msg/BatteryState", TypeHashes.SENSOR_MSGS_BATTERY_STATE)
    }
}
