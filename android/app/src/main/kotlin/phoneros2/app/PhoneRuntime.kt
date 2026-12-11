package phoneros2.app

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import phoneros2.ros.LinkState
import phoneros2.ros.RosLink
import phoneros2.ros.RouterClockSync
import phoneros2.ros.TopicStats
import phoneros2.ros.ZenohTransport
import phoneros2.sensors.ArCoreOptions
import phoneros2.sensors.ArCoreSource
import phoneros2.sensors.BatterySource
import phoneros2.sensors.BleScanSource
import phoneros2.sensors.CameraControl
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
import phoneros2.sensors.StaticTransformPublisher
import phoneros2.sensors.ThermalGovernor
import phoneros2.sensors.WifiScanSource
import phoneros2.sensors.magneticFieldSource
import phoneros2.sensors.pressureSource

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

/**
 * 動いている間だけ存在するもの（接続とセンサ）をまとめて持つ。
 *
 * システムのサービス（CameraManagerなど）は、アプリのContextから取る。サービスのContextはstartのたびに新しくなり、
 * Android 13のCameraManagerは、取ったContextごとにスレッドを1本作って残す（止めて始めるたびに1本ずつ増えた）。
 */
class PhoneRuntime(service: Context, settings: Settings, private val listener: RuntimeListener) : AutoCloseable {
    private val context: Context = service.applicationContext
    private val resources = ArrayDeque<AutoCloseable>()
    private val link: RosLink
    private val notices = LinkedHashMap<String, String>() // このオブジェクトのロックで守る
    private var closed = false // このオブジェクトのロックで守る

    fun topicStats(): List<TopicStats> = link.stats()

    init {
        keepAwake(context)
        val clock = PhoneClock(settings.clockFromRouter).also(resources::add)
        link = RosLink(
            settings.effectiveNamespace, NODE_NAME, settings.domainId, clock::nowNanos,
            openTransport = { ZenohTransport.open(settings.router) },
            onState = {
                Log.i(TAG, "接続: $it")
                listener.onLink(it)
            },
            // ルータの時計は、合わせない設定でも測る（どれだけずれているかを/diagnosticsに出す）
            onConnected = {
                clock.onConnecting()
                RouterClockSync(it, SystemClock::elapsedRealtimeNanos, clock::onRouterClock)
            },
        ).also(resources::add)
        resources += NetworkWatcher(context) {
            Log.i(TAG, "ネットワークが替わったので、つなぎ直す")
            link.reconnect()
        }
        startSensors(SensorEnvironment(context, link, clock, settings.deviceName, ::notice), settings)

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
        start(settings.gnss) { GnssSource(env, it, settings.gnssRaw) }
        start(settings.ble) { BleScanSource(env, it) }
        start(settings.wifi) { WifiScanSource(env, it) }
        val camera = startCamera(env, settings)
        if (camera != null && settings.camera.enabled) resources += ThermalGovernor(env, camera, settings.camera.rateHz)
        start(settings.commands) { CommandSource(env, camera, listener::onDisplay) }
        start(settings.serial.enabled) { SerialSource(env, settings.serial.baudRate) }
        start(settings.battery) { BatterySource(env, it) }
        start(settings.diagnostics) { DiagnosticsSource(env, settings.deviceName, it, ::problems) }
    }

    /** カメラは1つのものしか使えない。ARCoreを使うときは、画像もそちらから出す。 */
    private fun startCamera(env: SensorEnvironment, settings: Settings): CameraControl? {
        val tf = StaticTransformPublisher(env, settings.mount.toPose(), settings.camera.pose?.toPose())
        tf.publish(camera = null) // カメラの位置は、分かってから足す
        if (settings.arcore.enabled) {
            return start(true) {
                ArCoreSource(env, ArCoreOptions(
                    settings.arcore.depthRateHz, settings.arcore.publishTf, settings.mount.toPose(),
                    camera = settings.camera.takeIf { it.enabled }?.toOptions()), tf)
            }
        }
        return start(settings.camera.enabled) { CameraSource(env, settings.camera.toOptions()) }?.also { tf.publish(it.mounting) }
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
            notice(e.message!!, e.message)
            null
        } catch (e: Exception) { // 始めようとした瞬間にカメラやBluetoothを切られた、など
            Log.e(TAG, "センサを始められない", e)
            notice(e.toString(), "始められないセンサがあります（${e.message ?: e.javaClass.simpleName}）")
            null
        }
    }

    @Synchronized
    private fun problems(): List<String> = notices.values.toList()

    /** [about]について知らせることを置き換える。nullなら消す。 */
    @Synchronized
    private fun notice(about: String, message: String?) {
        if (closed) return
        val previous = if (message == null) notices.remove(about) else notices.put(about, message)
        if (previous == message) return
        if (message != null) Log.w(TAG, message)
        listener.onProblems(notices.values.toList())
    }

    /**
     * 画面を消しても、CPUとWi-Fiを眠らせない。
     * Android 14からは、Wi-Fiの分は画面が点いている間しか効かない。消えている間もつながったままだが、遅延は増えうる。
     */
    @Suppress("DEPRECATION") // 代わりのLOW_LATENCYは、Android 13でも画面が点いている間しか効かない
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
        synchronized(this) { closed = true } // 閉じている途中のセンサからの知らせを、止まった画面に出さない
        while (resources.isNotEmpty()) {
            // 1つ失敗しても、残り（接続やWakeLock）は必ず閉じる
            runCatching { resources.removeLast().close() }.onFailure { Log.e(TAG, "閉じられない", it) }
        }
    }
}
