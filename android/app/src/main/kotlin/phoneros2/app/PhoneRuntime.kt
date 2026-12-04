package phoneros2.app

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import phoneros2.cdr.StringMsg
import phoneros2.ros.LinkState
import phoneros2.ros.RosLink
import phoneros2.ros.ZenohTransport
import phoneros2.sensors.GnssSource
import phoneros2.sensors.IlluminanceSource
import phoneros2.sensors.ImuSource
import phoneros2.sensors.ImuVariance
import phoneros2.sensors.PhoneClock
import phoneros2.sensors.SensorEnvironment
import phoneros2.sensors.SensorUnavailable
import phoneros2.sensors.magneticFieldSource
import phoneros2.sensors.pressureSource
import kotlin.concurrent.fixedRateTimer

const val TAG = "PhoneRos2"
const val NODE_NAME = "phone_sensor_node"

/** 動いている間だけ存在するもの（接続とセンサ）をまとめて持つ。 */
class PhoneRuntime(context: Context, settings: Settings, onState: (LinkState) -> Unit) : AutoCloseable {
    private val resources = ArrayDeque<AutoCloseable>()
    private val mutableProblems = mutableListOf<String>()

    /** 動かせなかったセンサと、その理由。 */
    val problems: List<String> get() = mutableProblems

    init {
        keepAwake(context)
        val clock = PhoneClock().also(resources::add)
        val link = RosLink(
            settings.effectiveNamespace, NODE_NAME, settings.domainId, clock::nowNanos,
            openTransport = { ZenohTransport.open(settings.router) },
            onState = {
                Log.i(TAG, "接続: $it")
                onState(it)
            }).also(resources::add)
        startSensors(SensorEnvironment(context, link, clock, settings.deviceName), settings)

        val chatter = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        val timer = fixedRateTimer("chatter", daemon = true, period = 1000) {
            chatter.publish(StringMsg("hello from ${settings.deviceName} ${SystemClock.elapsedRealtime() / 1000}"))
        }
        resources += AutoCloseable { timer.cancel() }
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
    }

    /** 1つ動かせなくても、ほかは動かす。 */
    private fun start(config: SensorConfig, open: (Double) -> AutoCloseable) {
        if (!config.enabled) return
        try {
            resources += open(config.rateHz)
        } catch (e: SensorUnavailable) {
            Log.w(TAG, e.message!!)
            mutableProblems += e.message!!
        }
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
