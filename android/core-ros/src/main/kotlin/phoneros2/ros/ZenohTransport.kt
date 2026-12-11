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
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 本物のZenohセッション。clientモードで、指定したルータだけにつなぐ。 */
class ZenohTransport private constructor(private val session: Session, private val config: String) : RosTransport {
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

    /**
     * 自分のセッションから送ったものは、ルータを通らずに自分に届くので、ルータの時刻が付かない。
     * そこで、同じルータに2本目の小さなセッションを開き、そこから送った印を、このセッションで受ける
     * （docs/protocol-notes.md 10章）。このセッションの送り側は画像などで混むので、印は空いている2本目から送る。
     */
    override fun openClockProbe(onRouterTime: (id: Long, routerNtp64: Long) -> Unit): ClockProbe {
        val key = keyExpr("$CLOCK_PREFIX/$sessionId")
        val echo = Zenoh.open(Config.fromJson5(config).getOrThrow()).getOrThrow()
        var subscriber: AutoCloseable? = null
        try {
            // 送った側（2本目）が自分の時計で付けた時刻は使わない。ルータのIDは、ルータを起動し直すたびに変わるので、
            // 決めておけない（セッションは、10秒以内なら同じまま、起動し直したルータにつなぎ直す）
            val own = setOf(sessionId, echo.info().zid().getOrThrow().toString())
            subscriber = session.declareSubscriber(key, callback = { sample ->
                val stamp = sample.timestamp
                if (stamp != null && stamp.id.toString() !in own) {
                    val id = ByteBuffer.wrap(sample.payload.toBytes()).order(ByteOrder.LITTLE_ENDIAN).long
                    onRouterTime(id, stamp.ntp64.toLong())
                }
            }).getOrThrow()
            val publisher = echo.declarePublisher(key, PROBE_QOS, Encoding.ZENOH_BYTES, Reliability.RELIABLE).getOrThrow()
            return object : ClockProbe {
                override fun send(id: Long) {
                    val bytes = ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).putLong(id).array()
                    publisher.put(ZBytes.from(bytes)).getOrThrow()
                }

                override fun close() {
                    publisher.close()
                    subscriber.close()
                    echo.close()
                }
            }
        } catch (e: Exception) {
            subscriber?.close()
            echo.close()
            throw e
        }
    }

    override fun close() = session.close()

    companion object {
        private const val HEARTBEAT_MS = 500L
        private val PUSH_QOS = QoS(CongestionControl.DROP, Priority.DATA, express = false)
        // まとめずにすぐ送る
        private val PROBE_QOS = QoS(CongestionControl.DROP, Priority.REALTIME, express = true)

        /** ROSのキー（先頭がdomain_idの数字）や `@` で始まる管理用のキーと重ならない。 */
        private const val CLOCK_PREFIX = "phoneros2/clock"
        private val ENDPOINT = Regex("""(tcp|udp|tls|quic)/([A-Za-z0-9._-]+|\[[0-9A-Fa-f:.]+(%[A-Za-z0-9]+)?]):([0-9]{1,5})""")

        fun isValidEndpoint(endpoint: String): Boolean {
            val match = ENDPOINT.matchEntire(endpoint) ?: return false
            val host = match.groupValues[2]
            // 数字と点だけなら、名前ではなくIPv4のアドレス（999.1.1.1や10.0.0を、名前として通さない）
            if (host.all { it.isDigit() || it == '.' }) {
                val parts = host.split(".")
                // 0で始まる010などは、8進数と読まれて別のアドレスになりうる
                val bad = { part: String -> part.isEmpty() || part.length > 3 || part.toInt() > 255 || (part.length > 1 && part[0] == '0') }
                if (parts.size != 4 || parts.any(bad)) return false
            }
            return match.groupValues.last().toInt() in 1..65535
        }

        /** [endpoint] は `tcp/192.168.1.10:7447` の形。つながらなければ例外になる。 */
        fun open(endpoint: String): ZenohTransport {
            // 設定のJSONに埋め込むので、文字列を壊す文字は受け付けない
            require(isValidEndpoint(endpoint)) { "エンドポイントが正しくない: $endpoint" }
            val config = """{ mode: "client", connect: { endpoints: ["$endpoint"] }, scouting: { multicast: { enabled: false } } }"""
            return ZenohTransport(Zenoh.open(Config.fromJson5(config).getOrThrow()).getOrThrow(), config)
        }

        private fun keyExpr(key: String): KeyExpr = KeyExpr.tryFrom(key).getOrThrow()
    }
}
