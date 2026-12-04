package phoneros2.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import phoneros2.cdr.Imu
import phoneros2.cdr.Quaternion
import phoneros2.cdr.Vector3
import phoneros2.ros.Qos

/** 各軸に同じ値を入れる分散。 */
class ImuVariance(val orientation: Double, val angularVelocity: Double, val linearAcceleration: Double)

/**
 * `imu/data`（姿勢付き）と`imu/data_raw`（姿勢なし）。
 *
 * Androidの端末座標（画面の右がx、上がy、手前がz）と世界座標（東、北、上）は、どちらもROSの約束（REP-103、145）と
 * 合うので、値はそのまま使う。
 */
class ImuSource(private val env: SensorEnvironment, rateHz: Double, variance: ImuVariance) :
    SensorEventListener, AutoCloseable {
    private val manager = env.context.getSystemService(SensorManager::class.java)
    private val withOrientation = env.link.publisher<Imu>("imu/data", Imu.TYPE, Qos.SENSOR_DATA, QUEUE)
    private val raw = env.link.publisher<Imu>("imu/data_raw", Imu.TYPE, Qos.SENSOR_DATA, QUEUE)
    private val thread = SensorThread("imu")
    private val limiter = RateLimiter(rateHz)
    private val combiner = ImuCombiner { if (limiter.accept(it.timeNanos)) publish(it) }

    private val orientationCovariance = diagonal(variance.orientation)
    private val angularVelocityCovariance = diagonal(variance.angularVelocity)
    private val linearAccelerationCovariance = diagonal(variance.linearAcceleration)
    private val noOrientation = DoubleArray(9).also { it[0] = -1.0 } // msgの決まりで、姿勢がない印

    init {
        try {
            val period = (1_000_000 / rateHz).toInt()
            // 回転ベクトルがない端末でもimu/data_rawは出せるので、必須にしない
            for ((type, label) in listOf(
                Sensor.TYPE_ACCELEROMETER to "加速度", Sensor.TYPE_GYROSCOPE to "ジャイロ", Sensor.TYPE_ROTATION_VECTOR to null)) {
                val sensor = manager.getDefaultSensor(type)
                if (sensor != null) {
                    manager.registerListener(this, sensor, period, 0, thread.handler)
                } else if (label != null) {
                    throw SensorUnavailable("IMU：${label}センサがありません")
                }
            }
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER ->
                combiner.onAccel(event.timestamp, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
            Sensor.TYPE_GYROSCOPE ->
                combiner.onGyro(event.timestamp, v[0].toDouble(), v[1].toDouble(), v[2].toDouble())
            Sensor.TYPE_ROTATION_VECTOR -> {
                val wxyz = FloatArray(4)
                SensorManager.getQuaternionFromVector(wxyz, v)
                combiner.onRotation(event.timestamp, Quaternion(
                    wxyz[1].toDouble(), wxyz[2].toDouble(), wxyz[3].toDouble(), wxyz[0].toDouble()))
            }
        }
    }

    private fun publish(sample: ImuSample) {
        val header = env.header(sample.timeNanos, "imu_link")
        val gyro = sample.gyro.let { Vector3(it[0], it[1], it[2]) }
        val accel = sample.accel.let { Vector3(it[0], it[1], it[2]) }
        fun message(orientation: Quaternion, covariance: DoubleArray) = Imu(
            header, orientation, covariance, gyro, angularVelocityCovariance, accel, linearAccelerationCovariance)
        raw.publish(message(Quaternion.IDENTITY, noOrientation))
        sample.orientation?.let { withOrientation.publish(message(it, orientationCovariance)) }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    override fun close() {
        manager.unregisterListener(this)
        thread.close()
        withOrientation.close()
        raw.close()
    }

    private companion object {
        const val QUEUE = 20

        fun diagonal(variance: Double) = DoubleArray(9).also {
            it[0] = variance
            it[4] = variance
            it[8] = variance
        }
    }
}
