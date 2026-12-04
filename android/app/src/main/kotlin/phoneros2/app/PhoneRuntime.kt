package phoneros2.app

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log
import phoneros2.cdr.TFMessage
import phoneros2.ros.LinkState
import phoneros2.ros.Qos
import phoneros2.ros.RosLink
import phoneros2.ros.TopicStats
import phoneros2.ros.ZenohTransport
import phoneros2.sensors.BatterySource
import phoneros2.sensors.CameraOptions
import phoneros2.sensors.CameraSource
import phoneros2.sensors.CommandSource
import phoneros2.sensors.DiagnosticsSource
import phoneros2.sensors.GnssSource
import phoneros2.sensors.IlluminanceSource
import phoneros2.sensors.ImuSource
import phoneros2.sensors.ImuVariance
import phoneros2.sensors.PhoneClock
import phoneros2.sensors.SensorEnvironment
import phoneros2.sensors.SensorUnavailable
import phoneros2.sensors.SerialSource
import phoneros2.sensors.ThermalGovernor
import phoneros2.sensors.magneticFieldSource
import phoneros2.sensors.opticalFrameOfLink
import phoneros2.sensors.pressureSource
import phoneros2.sensors.staticTransforms
import java.util.concurrent.CopyOnWriteArrayList

const val TAG = "PhoneRos2"
const val NODE_NAME = "phone_sensor_node"

private fun CameraConfig.toOptions() =
    CameraOptions(lens, width, height, rateHz, jpegQuality, encoder, calibration?.toCalibration())

/** 動いている間に起きたこと。どのスレッドからも呼ばれる。 */
interface RuntimeListener {
    fun onLink(state: LinkState)

    /** 動かせなかったセンサとその理由など、利用者に知らせることの一覧。 */
    fun onProblems(problems: List<String>)

    /** PCから`cmd/display`で送られた文字。 */
    fun onDisplay(text: String)
}

/** 動いている間だけ存在するもの（接続とセンサ）をまとめて持つ。 */
class PhoneRuntime(context: Context, settings: Settings, private val listener: RuntimeListener) : AutoCloseable {
    private val resources = ArrayDeque<AutoCloseable>()
    private val link: RosLink
    private val problems = CopyOnWriteArrayList<String>()

    fun topicStats(): List<TopicStats> = link.stats()

    init {
        keepAwake(context)
        val clock = PhoneClock().also(resources::add)
        link = RosLink(
            settings.effectiveNamespace, NODE_NAME, settings.domainId, clock::nowNanos,
            openTransport = { ZenohTransport.open(settings.router) },
            onState = {
                Log.i(TAG, "接続: $it")
                listener.onLink(it)
            }).also(resources::add)
        resources += NetworkWatcher(context) {
            Log.i(TAG, "ネットワークが替わったので、つなぎ直す")
            link.reconnect()
        }
        startSensors(SensorEnvironment(context, link, clock, settings.deviceName, notice = ::report), settings)

        link.start()
    }

    private fun startSensors(env: SensorEnvironment, settings: Settings) {
        start(settings.imu) { rate ->
            val variance = settings.imuVariance
            ImuSource(env, rate, ImuVariance(variance.orientation, variance.angularVelocity, variance.linearAcceleration))
        }
        start(settings.mag) { magneticFieldSource(env, it) }
        start(settings.pressure) { pressureSource(env, it) }
        start(settings.illuminance) { IlluminanceSource(env, it) }
        start(settings.gnss) { GnssSource(env, it) }
        val camera = start(settings.camera.enabled) { CameraSource(env, settings.camera.toOptions()) }
        if (camera != null) resources += ThermalGovernor(env, camera, settings.camera.rateHz)
        publishStaticTransforms(env, settings, camera)
        start(settings.commands) { CommandSource(env, camera, listener::onDisplay) }
        start(settings.serial.enabled) { SerialSource(env, settings.serial.baudRate) }
        start(settings.battery) { BatterySource(env, it) }
        start(settings.diagnostics) { DiagnosticsSource(env, settings.deviceName, it) { problems } }
    }

    private fun publishStaticTransforms(env: SensorEnvironment, settings: Settings, camera: CameraSource?) {
        val cameraPose = settings.camera.pose?.toPose()
        val transforms = staticTransforms(
            env::frame, settings.mount.toPose(),
            cameraPosition = camera?.let { cameraPose?.position ?: it.position },
            opticalRotation = camera?.let { cameraPose?.rotation?.let(::opticalFrameOfLink) ?: it.opticalRotation })
        env.link.publisher<TFMessage>("/tf_static", TFMessage.TYPE, Qos.STATIC_TF).publish(TFMessage(transforms))
    }

    private fun start(config: SensorConfig, open: (Double) -> AutoCloseable) {
        start(config.enabled) { open(config.rateHz) }
    }

    /** 1つ動かせなくても、ほかは動かす。 */
    private fun <T : AutoCloseable> start(enabled: Boolean, open: () -> T): T? {
        if (!enabled) return null
        return try {
            open().also(resources::add)
        } catch (e: SensorUnavailable) {
            report(e.message!!)
            null
        }
    }

    private fun report(problem: String) {
        Log.w(TAG, problem)
        problems += problem
        listener.onProblems(problems.toList())
    }

    /** 画面を消しても、CPUとWi-Fiを眠らせない。 */
    @Suppress("DEPRECATION") // HIGH_PERFの代わりのLOW_LATENCYは、画面が点いている間しか効かない
    private fun keepAwake(context: Context) {
        val cpu = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$TAG:cpu")
        val wifi = context.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$TAG:wifi")
        cpu.acquire()
        wifi.acquire()
        resources += AutoCloseable {
            wifi.release()
            cpu.release()
        }
    }

    /** 接続を試している途中だと数秒かかる。メインスレッドから呼ばないこと。 */
    override fun close() {
        while (resources.isNotEmpty()) resources.removeLast().close()
    }
}
