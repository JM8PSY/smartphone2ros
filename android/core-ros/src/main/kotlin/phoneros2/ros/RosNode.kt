package phoneros2.ros

import phoneros2.cdr.RosMessage
import phoneros2.cdr.RosType
import java.util.concurrent.atomic.AtomicInteger

/**
 * PCのROS 2から普通のノードに見えるノード。1つのZenohセッションに1つだけ作る。
 *
 * [clockNanos] はattachmentに入れる送信時刻（UNIXエポックからのナノ秒）。
 */
class RosNode(
    private val transport: RosTransport,
    val namespace: String,
    val name: String,
    private val domainId: Int,
    private val clockNanos: () -> Long,
) : AutoCloseable {
    private val nextEntityId = AtomicInteger(NODE_ID + 1)
    private val entities = ArrayDeque<AutoCloseable>()
    private var closed = false

    init {
        require(RosNames.isValidNamespace(namespace)) { "名前空間が正しくない: $namespace" }
        require(RosNames.isValidSegment(name)) { "ノード名が正しくない: $name" }
        entities += transport.declareToken(
            RmwZenoh.nodeToken(domainId, transport.sessionId, NODE_ID, namespace, name))
    }

    fun <M : RosMessage> createPublisher(topic: String, type: RosType, qos: Qos = Qos.DEFAULT): RosPublisher<M> {
        val fullTopic = resolve(topic)
        val token = endpointToken(EndpointKind.PUBLISHER, fullTopic, type, qos)
        val publisher = RosPublisher<M>(
            transport.declarePublisher(RmwZenoh.topicKey(domainId, fullTopic, type), qos),
            transport.declareToken(token), RmwZenoh.gid(token), clockNanos)
        return register(publisher)
    }

    /** [onPayload]にはCDRのまま渡す。戻り値を閉じると、購読をやめる。 */
    fun createSubscription(topic: String, type: RosType, qos: Qos, onPayload: (ByteArray) -> Unit): AutoCloseable {
        val fullTopic = resolve(topic)
        val subscriber = transport.declareSubscriber(RmwZenoh.topicKey(domainId, fullTopic, type), onPayload)
        val token = transport.declareToken(endpointToken(EndpointKind.SUBSCRIPTION, fullTopic, type, qos))
        return register(AutoCloseable {
            token.close()
            subscriber.close()
        })
    }

    private fun resolve(topic: String): String = RosNames.resolve(namespace, topic).also {
        require(RosNames.isValidTopic(it)) { "トピック名が正しくない: $it" }
    }

    private fun endpointToken(kind: EndpointKind, topic: String, type: RosType, qos: Qos) = RmwZenoh.endpointToken(
        kind, domainId, transport.sessionId, NODE_ID, nextEntityId.getAndIncrement(),
        namespace, name, topic, type, qos.token)

    private fun <T : AutoCloseable> register(entity: T): T = synchronized(entities) {
        if (closed) {
            entity.close()
            error("ノードはすでに閉じている")
        }
        entities += entity
        entity
    }

    /** 作ったのと逆の順に閉じる。ノード自身のtokenは最後になる。 */
    override fun close() = synchronized(entities) {
        closed = true
        while (entities.isNotEmpty()) entities.removeLast().close()
    }

    private companion object {
        const val NODE_ID = 0
    }
}

class RosPublisher<M : RosMessage> internal constructor(
    private val publisher: TransportPublisher,
    private val token: AutoCloseable,
    private val gid: ByteArray,
    private val clockNanos: () -> Long,
) : AutoCloseable {
    private val lock = Any()
    private var sequence = 0L
    private var closed = false

    /** どのスレッドから呼んでもよい。閉じた後の呼び出しは無視する（止める途中のセンサから届くため）。 */
    fun publish(message: M) {
        val payload = message.toPayload()
        synchronized(lock) {
            if (closed) return
            publisher.put(payload, RmwZenoh.attachment(++sequence, clockNanos(), gid))
        }
    }

    override fun close() = synchronized(lock) {
        if (closed) return@synchronized
        closed = true
        token.close()
        publisher.close()
    }
}
