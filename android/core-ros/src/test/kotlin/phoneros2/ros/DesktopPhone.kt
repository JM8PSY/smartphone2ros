package phoneros2.ros

import phoneros2.cdr.Header
import phoneros2.cdr.Imu
import phoneros2.cdr.Quaternion
import phoneros2.cdr.StringMsg
import phoneros2.cdr.TFMessage
import phoneros2.cdr.Time
import phoneros2.cdr.TransformStamped
import phoneros2.cdr.Vector3
import kotlin.concurrent.fixedRateTimer

/**
 * PC上で動く偽スマホ。アプリと同じcore-cdrとcore-rosを使い、本物のROS 2と照合するために動かす。
 * 使うのは tools/interop/。接続の状態を標準出力に書き、標準入力が閉じたら正しく閉じて終わる。
 */
fun main(args: Array<String>) {
    val (endpoint, domainId) = args
    val link = RosLink(
        "/phone/desktop", "phone_sensor_node", domainId.toInt(), ::wallClockNanos,
        openTransport = { ZenohTransport.open(endpoint) }, onState = ::println,
        onConnected = { transport ->
            // ルータは同じPCにあるので、測ったルータの時計とこのPCの時計の差は、ほぼ0になるはず
            RouterClockSync(transport, System::nanoTime, { measured ->
                val local = System.currentTimeMillis() * 1_000_000 - System.nanoTime()
                println("clock ${(measured.offsetNanos - local) / 1e6} ${measured.roundTripNanos / 1e6}")
            }, RouterClockSync.Timing(periodMs = 1_000))
        })
    link.use {
        val chatter = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        val imu = link.publisher<Imu>("imu/data", Imu.TYPE, Qos.SENSOR_DATA)
        val tf = link.publisher<TFMessage>("/tf_static", TFMessage.TYPE, Qos.STATIC_TF)
        tf.publish(TFMessage(listOf(TransformStamped(
            Header(Time(0, 0), "desktop_base_link"), "desktop_imu_link",
            Vector3(1.0, 2.0, 3.0), Quaternion.IDENTITY))))
        link.subscribe("cmd/say", StringMsg.TYPE, StringMsg::read) { println("say ${it.data}") }
        link.start()
        var count = 0
        fixedRateTimer(daemon = true, period = 100) { chatter.publish(StringMsg("こんにちは ${count++}")) }
        fixedRateTimer(daemon = true, period = 5) { imu.publish(sampleImu(wallClockNanos())) }
        while (System.`in`.read() >= 0) Unit
    }
}

private fun wallClockNanos() = System.currentTimeMillis() * 1_000_000

private fun sampleImu(nanos: Long) = Imu(
    Header(Time.ofNanos(nanos), "desktop_imu_link"),
    Quaternion.IDENTITY, DoubleArray(9) { it.toDouble() },
    Vector3(0.1, 0.2, 0.3), DoubleArray(9),
    Vector3(0.0, 0.0, 9.8), DoubleArray(9))
