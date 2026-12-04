package phoneros2.ros

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/** 本物のrmw_zenohノードからキャプチャした文字列を、同じ値から組み直せることを確かめる。 */
class RmwZenohTest {
    @ParameterizedTest
    @MethodSource("goldens")
    fun `rebuilds the captured topic key`(g: Golden) {
        assertEquals(g.key, RmwZenoh.topicKey(0, g.topic, g.type))
    }

    @ParameterizedTest
    @MethodSource("goldens")
    fun `rebuilds the captured node token`(g: Golden) {
        assertEquals(g.nodeLiveliness, RmwZenoh.nodeToken(0, g.sessionId, g.nodeId, g.namespace, g.nodeName))
    }

    @ParameterizedTest
    @MethodSource("goldens")
    fun `rebuilds the captured publisher token`(g: Golden) {
        assertEquals(
            g.liveliness,
            RmwZenoh.endpointToken(
                EndpointKind.PUBLISHER, 0, g.sessionId, g.nodeId, g.entityId,
                g.namespace, g.nodeName, g.topic, g.type, g.qosToken))
    }

    @Test
    fun `rebuilds the captured subscription token`() {
        val captured = javaClass.getResource("/golden/listener_subscription.txt")!!.readText().trim()
        val f = captured.split("/")
        assertEquals(
            captured,
            RmwZenoh.endpointToken(
                EndpointKind.SUBSCRIPTION, 0, f[2], f[3].toInt(), f[4].toInt(),
                "/", f[8], "/chatter", Golden("talker_string").type, f[12]))
    }

    @ParameterizedTest
    @MethodSource("goldens")
    fun `rebuilds the captured attachment from its publisher token`(g: Golden) {
        val captured = g.attachment.hexToByteArray()
        val longs = java.nio.ByteBuffer.wrap(captured).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(
            g.attachment,
            RmwZenoh.attachment(longs.getLong(0), longs.getLong(8), RmwZenoh.gid(g.liveliness)).toHexString())
    }

    @Test
    fun `QoS constants equal the tokens captured from nodes with the same QoS`() {
        assertEquals(Golden("string").qosToken, Qos.DEFAULT.token)
        assertEquals(Golden("imu").qosToken, Qos.SENSOR_DATA.token)
        assertEquals(Golden("tf_static").qosToken, Qos.STATIC_TF.token)
        // AdvancedPublisherが要るのは、本物のノードが@advのtokenを出していたQoSだけ
        assertEquals(true, Golden("tf_static").hasAdvancedPublisher && Qos.STATIC_TF.transientLocal)
        assertEquals(false, Golden("string").hasAdvancedPublisher || Qos.DEFAULT.transientLocal)
        assertEquals(false, Golden("imu").hasAdvancedPublisher || Qos.SENSOR_DATA.transientLocal)
    }

    companion object {
        @JvmStatic
        fun goldens() = Golden.ALL
    }
}
