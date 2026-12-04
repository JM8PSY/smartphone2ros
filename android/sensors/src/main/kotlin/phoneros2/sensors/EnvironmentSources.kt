package phoneros2.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import phoneros2.cdr.FluidPressure
import phoneros2.cdr.Illuminance
import phoneros2.cdr.MagneticField
import phoneros2.cdr.RosMessage
import phoneros2.cdr.RosType
import phoneros2.cdr.Vector3
import phoneros2.ros.Qos

/** 1つのセンサの値を、1つのトピックにそのまま流す。 */
class EventSource<M : RosMessage>(
    env: SensorEnvironment, sensorType: Int, label: String, topic: String, rosType: RosType, rateHz: Double,
    private val convert: (SensorEvent) -> M,
) : SensorEventListener, AutoCloseable {
    private val manager = env.context.getSystemService(SensorManager::class.java)
    private val sensor = manager.getDefaultSensor(sensorType) ?: throw SensorUnavailable("$label：センサがありません")
    private val publisher = env.link.publisher<M>(topic, rosType, Qos.SENSOR_DATA, queueSize = 5)
    private val limiter = RateLimiter(rateHz)
    private val thread = SensorThread(topic)

    init {
        manager.registerListener(this, sensor, (1_000_000 / rateHz).toInt(), 0, thread.handler)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (limiter.accept(event.timestamp)) publisher.publish(convert(event))
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    override fun close() {
        manager.unregisterListener(this)
        thread.close()
        publisher.close()
    }
}

/** `mag`。マイクロテスラをテスラに直す。 */
fun magneticFieldSource(env: SensorEnvironment, rateHz: Double): AutoCloseable =
    EventSource(env, Sensor.TYPE_MAGNETIC_FIELD, "磁気", "mag", MagneticField.TYPE, rateHz) { event ->
        val (x, y, z) = event.values.map { it * 1e-6 }
        MagneticField(env.header(event.timestamp, "imu_link"), Vector3(x, y, z), UNKNOWN_COVARIANCE)
    }

/** `pressure`。ヘクトパスカルをパスカルに直す。 */
fun pressureSource(env: SensorEnvironment, rateHz: Double): AutoCloseable =
    EventSource(env, Sensor.TYPE_PRESSURE, "気圧", "pressure", FluidPressure.TYPE, rateHz) { event ->
        FluidPressure(env.header(event.timestamp, "base_link"), event.values[0] * 100.0, variance = 0.0)
    }

/**
 * `illuminance`。照度センサは値が変わったときしか届かないので、最後の値を決まった間隔で送る。
 */
class IlluminanceSource(private val env: SensorEnvironment, rateHz: Double) : SensorEventListener, AutoCloseable {
    private val manager = env.context.getSystemService(SensorManager::class.java)
    private val sensor = manager.getDefaultSensor(Sensor.TYPE_LIGHT) ?: throw SensorUnavailable("照度：センサがありません")
    private val publisher = env.link.publisher<Illuminance>("illuminance", Illuminance.TYPE, Qos.SENSOR_DATA, queueSize = 5)
    private val thread = SensorThread("illuminance")
    private val periodMs = (1000 / rateHz).toLong()
    private var lux: Float? = null // センサのスレッドだけが触る

    private val tick = object : Runnable {
        override fun run() {
            lux?.let {
                val header = env.header(SystemClock.elapsedRealtimeNanos(), "base_link")
                publisher.publish(Illuminance(header, it.toDouble(), variance = 0.0))
            }
            thread.handler.postDelayed(this, periodMs)
        }
    }

    init {
        manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0, thread.handler)
        thread.handler.post(tick)
    }

    override fun onSensorChanged(event: SensorEvent) {
        lux = event.values[0]
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    override fun close() {
        manager.unregisterListener(this)
        thread.close()
        publisher.close()
    }
}

/** msgの決まりで、すべて0は「分からない」。 */
private val UNKNOWN_COVARIANCE = DoubleArray(9)
