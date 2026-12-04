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
 * 使うのは tools/interop/。標準入力が閉じたら、ノードを正しく閉じて終わる。
 */
fun main(args: Array<String>) {
    val (endpoint, domainId) = args
    ZenohTransport.open(endpoint).use { transport ->
        val node = RosNode(transport, "/phone/desktop", "phone_sensor_node", domainId.toInt(), ::wallClockNanos)
        node.use {
            val chatter = node.createPublisher<StringMsg>("chatter", StringMsg.TYPE)
            val imu = node.createPublisher<Imu>("imu/data", Imu.TYPE, Qos.SENSOR_DATA)
            val tf = node.createPublisher<TFMessage>("/tf_static", TFMessage.TYPE, Qos.STATIC_TF)
            tf.publish(TFMessage(listOf(TransformStamped(
                Header(Time(0, 0), "desktop_base_link"), "desktop_imu_link",
                Vector3(1.0, 2.0, 3.0), Quaternion.IDENTITY))))
            var count = 0
            fixedRateTimer(daemon = true, period = 100) {
                if (count == 0) println("READY") // 宣言が済んだ印
                chatter.publish(StringMsg("こんにちは ${count++}"))
            }
            fixedRateTimer(daemon = true, period = 5) { imu.publish(sampleImu(wallClockNanos())) }
            while (System.`in`.read() >= 0) Unit
        }
    }
}

private fun wallClockNanos() = System.currentTimeMillis() * 1_000_000

private fun sampleImu(nanos: Long) = Imu(
    Header(Time.ofNanos(nanos), "desktop_imu_link"),
    Quaternion.IDENTITY, DoubleArray(9) { it.toDouble() },
    Vector3(0.1, 0.2, 0.3), DoubleArray(9),
    Vector3(0.0, 0.0, 9.8), DoubleArray(9))
