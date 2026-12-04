package phoneros2.app

import android.os.SystemClock
import android.util.Log
import phoneros2.cdr.StringMsg
import phoneros2.ros.LinkState
import phoneros2.ros.RosLink
import phoneros2.ros.ZenohTransport
import java.util.Timer
import kotlin.concurrent.fixedRateTimer

const val TAG = "PhoneRos2"
const val NODE_NAME = "phone_sensor_node"

/** 動いている間だけ存在するもの（接続とセンサ）をまとめて持つ。 */
class PhoneRuntime(settings: Settings, onState: (LinkState) -> Unit) : AutoCloseable {
    private val link = RosLink(
        settings.effectiveNamespace, NODE_NAME, settings.domainId, ::wallClockNanos,
        openTransport = { ZenohTransport.open(settings.router) },
        onState = {
            Log.i(TAG, "接続: $it")
            onState(it)
        })
    private val chatterTimer: Timer

    init {
        val chatter = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        link.start()
        chatterTimer = fixedRateTimer("chatter", daemon = true, period = 1000) {
            chatter.publish(StringMsg("hello from ${settings.deviceName} ${SystemClock.elapsedRealtime() / 1000}"))
        }
    }

    /** 接続を試している途中だと数秒かかる。メインスレッドから呼ばないこと。 */
    override fun close() {
        chatterTimer.cancel()
        link.close()
    }
}

private fun wallClockNanos() = System.currentTimeMillis() * 1_000_000
