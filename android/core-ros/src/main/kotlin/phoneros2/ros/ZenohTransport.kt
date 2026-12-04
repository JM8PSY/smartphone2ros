package phoneros2.ros

import io.zenoh.Config
import io.zenoh.Session
import io.zenoh.Zenoh
import io.zenoh.annotations.Unstable
import io.zenoh.bytes.Encoding
import io.zenoh.bytes.ZBytes
import io.zenoh.ext.CacheConfig
import io.zenoh.ext.HeartbeatMode
import io.zenoh.ext.MissDetectionConfig
import io.zenoh.keyexpr.KeyExpr
import io.zenoh.qos.CongestionControl
import io.zenoh.qos.Priority
import io.zenoh.qos.QoS
import io.zenoh.qos.Reliability

/** 本物のZenohセッション。clientモードで、指定したルータだけにつなぐ。 */
class ZenohTransport private constructor(private val session: Session) : RosTransport {
    override val sessionId: String = session.info().zid().getOrThrow().toString()

    override val isConnected: Boolean get() = session.info().routersZid().getOrDefault(emptyList()).isNotEmpty()

    override fun declareToken(key: String): AutoCloseable =
        session.liveliness().declareToken(keyExpr(key)).getOrThrow()

    @OptIn(Unstable::class)
    override fun declarePublisher(key: String, qos: Qos): TransportPublisher {
        val reliability = if (qos.reliable) Reliability.RELIABLE else Reliability.BEST_EFFORT
        if (!qos.transientLocal) {
            val publisher = session.declarePublisher(
                keyExpr(key), PUSH_QOS, Encoding.ZENOH_BYTES, reliability).getOrThrow()
            return object : TransportPublisher {
                override fun put(payload: ByteArray, attachment: ByteArray) =
                    publisher.put(ZBytes.from(payload), attachment = ZBytes.from(attachment)).getOrThrow()

                override fun close() = publisher.close()
            }
        }
        // 後から購読した側にも届けるには、rmw_zenohと同じ設定のAdvancedPublisherが要る（docs/protocol-notes.md 7章）
        val publisher = session.declareAdvancedPublisher(
            keyExpr(key), PUSH_QOS, Encoding.ZENOH_BYTES, reliability,
            cacheConfig = CacheConfig(maxSamples = qos.depth.toLong()),
            sampleMissDetection = MissDetectionConfig(HeartbeatMode.SporadicHeartbeat(HEARTBEAT_MS)),
            publisherDetection = true).getOrThrow()
        return object : TransportPublisher {
            override fun put(payload: ByteArray, attachment: ByteArray) =
                publisher.put(ZBytes.from(payload), attachment = ZBytes.from(attachment)).getOrThrow()

            override fun close() = publisher.close()
        }
    }

    override fun declareSubscriber(key: String, onPayload: (ByteArray) -> Unit): AutoCloseable =
        session.declareSubscriber(keyExpr(key), callback = { onPayload(it.payload.toBytes()) }).getOrThrow()

    override fun close() = session.close()

    companion object {
        private const val HEARTBEAT_MS = 500L
        private val PUSH_QOS = QoS(CongestionControl.DROP, Priority.DATA, express = false)
        private val ENDPOINT = Regex("""(tcp|udp|tls|quic)/([A-Za-z0-9._-]+|\[[0-9A-Fa-f:.]+(%[A-Za-z0-9]+)?]):([0-9]{1,5})""")

        fun isValidEndpoint(endpoint: String): Boolean =
            ENDPOINT.matchEntire(endpoint)?.let { it.groupValues.last().toInt() in 1..65535 } ?: false

        /** [endpoint] は `tcp/192.168.1.10:7447` の形。つながらなければ例外になる。 */
        fun open(endpoint: String): ZenohTransport {
            // 設定のJSONに埋め込むので、文字列を壊す文字は受け付けない
            require(isValidEndpoint(endpoint)) { "エンドポイントが正しくない: $endpoint" }
            val config = Config.fromJson5(
                """{ mode: "client", connect: { endpoints: ["$endpoint"] }, scouting: { multicast: { enabled: false } } }""",
            ).getOrThrow()
            return ZenohTransport(Zenoh.open(config).getOrThrow())
        }

        private fun keyExpr(key: String): KeyExpr = KeyExpr.tryFrom(key).getOrThrow()
    }
}
