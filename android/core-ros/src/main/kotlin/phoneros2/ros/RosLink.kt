package phoneros2.ros

import phoneros2.cdr.CdrReader
import phoneros2.cdr.RosMessage
import phoneros2.cdr.RosType
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

sealed interface LinkState {
    data object Stopped : LinkState
    data object Connecting : LinkState
    data object Connected : LinkState

    /** つながっていたルータが見えなくなった。 */
    data object Lost : LinkState

    /** つながらなかった。少し待って、もう一度試す。 */
    data class Retrying(val reason: String) : LinkState
}

/** [dropped]は、つながっていないか、送信に失敗して捨てた数。 */
data class TopicStats(val topic: String, val published: Long, val dropped: Long)

/** センサから見た送り口。どのスレッドから呼んでもよく、例外を投げない。 */
interface MessagePublisher<M : RosMessage> : AutoCloseable {
    fun publish(message: M)
}

/**
 * ルータへの接続を保ち続けるノード。
 *
 * センサは一度だけ[publisher]を作ればよい。切れている間に送ったものは捨て、つながり直したら
 * 新しいセッションの上にノードとPublisherを作り直す。
 */
class RosLink(
    private val namespace: String,
    private val nodeName: String,
    private val domainId: Int,
    private val clockNanos: () -> Long,
    private val openTransport: () -> RosTransport,
    private val onState: (LinkState) -> Unit = {},
    private val timing: Timing = Timing(),
    /**
     * セッションを開くたびに、ノードやトピックを宣言する前に呼ぶ（ルータの時計を測る、など）。
     * 戻り値はそのセッションを閉じるときに閉じる。失敗しても接続は続ける。
     */
    private val onConnected: (RosTransport) -> AutoCloseable? = { null },
) : AutoCloseable {
    /** 一時的な切断はZenohが自分でつなぎ直す。[lostTimeoutMs]待っても戻らなければ、セッションごと開き直す。 */
    class Timing(val retryMs: Long = 2000, val pollMs: Long = 500, val lostTimeoutMs: Long = 10_000)

    private enum class Signal { RECONNECT, STOP }

    private val signals = LinkedBlockingQueue<Signal>()
    private val lock = Any()
    private val endpoints = mutableListOf<LinkEndpoint>() // lockで守る
    private var node: RosNode? = null // lockで守る
    private var sessionResource: AutoCloseable? = null // workerのスレッドだけが触る
    private var worker: Thread? = null

    @Volatile
    var state: LinkState = LinkState.Stopped
        private set(value) {
            if (field == value) return
            field = value
            onState(value)
        }

    fun start() {
        check(worker == null) { "すでに始めている" }
        worker = thread(name = "ros-link") { run() }
    }

    /** ネットワークが変わったときに呼ぶ。切断の検出を待たずに開き直す。 */
    fun reconnect() {
        signals += Signal.RECONNECT
    }

    /** すべて取り消して終わる。接続を試している途中なら、それが終わるまで待つ。 */
    override fun close() {
        signals += Signal.STOP
        worker?.join()
        synchronized(lock) { endpoints.forEach { it.stop() } }
    }

    /**
     * [queueSize]が0なら、呼んだスレッドでそのまま送る。1以上なら専用のスレッドで送り、
     * 送信が詰まっている間に[queueSize]件を超えた分は、古いものから捨てる。
     */
    fun <M : RosMessage> publisher(
        topic: String, type: RosType, qos: Qos = Qos.DEFAULT, queueSize: Int = 0,
    ): MessagePublisher<M> = add(LinkPublisher<M>(topic, type, qos, queueSize))

    /**
     * 購読する。[onMessage]は通信のスレッドから呼ばれるので、時間のかかることをしない。
     * 壊れたメッセージと、[onMessage]の例外は無視する（1通のために、以後を受け取れなくなるのを防ぐ）。
     */
    fun <M> subscribe(
        topic: String, type: RosType, read: (CdrReader) -> M, qos: Qos = Qos.DEFAULT, onMessage: (M) -> Unit,
    ): AutoCloseable = add(LinkSubscription(topic, type, qos) { payload ->
        try {
            onMessage(read(CdrReader(payload)))
        } catch (_: Exception) {
        }
    })

    fun stats(): List<TopicStats> =
        synchronized(lock) { endpoints.filterIsInstance<LinkPublisher<*>>() }.map { it.stats() }

    private fun <E : LinkEndpoint> add(endpoint: E): E = synchronized(lock) {
        endpoints += endpoint
        node?.let(endpoint::bind)
        endpoint
    }

    private fun run() {
        var running = true
        while (running) {
            state = LinkState.Connecting
            val transport = try {
                connect()
            } catch (e: Exception) {
                state = LinkState.Retrying(e.message ?: e.toString())
                running = signals.poll(timing.retryMs, TimeUnit.MILLISECONDS) != Signal.STOP
                continue
            }
            state = LinkState.Connected
            running = watch(transport) != Signal.STOP
            disconnect(transport)
        }
        state = LinkState.Stopped
    }

    private fun connect(): RosTransport {
        // 開いている間に来た要求（ネットワークが替わった）は、開き終えてから応える。開く前の要求は、これで満たされる
        signals.remove(Signal.RECONNECT)
        val transport = openTransport()
        sessionResource = try {
            onConnected(transport)
        } catch (_: Exception) {
            null
        }
        try {
            synchronized(lock) {
                val opened = RosNode(transport, namespace, nodeName, domainId, clockNanos)
                node = opened
                endpoints.forEach { it.bind(opened) }
            }
        } catch (e: Exception) {
            disconnect(transport)
            throw e
        }
        return transport
    }

    private fun disconnect(transport: RosTransport) {
        synchronized(lock) {
            endpoints.forEach { it.unbind() }
            node?.close()
            node = null
        }
        sessionResource?.let { runCatching { it.close() } }
        sessionResource = null
        transport.close()
    }

    /** 開き直すか止めるべきときに戻る。 */
    private fun watch(transport: RosTransport): Signal {
        var lostSince: Long? = null
        while (true) {
            signals.poll(timing.pollMs, TimeUnit.MILLISECONDS)?.let { return it }
            if (transport.isConnected) {
                lostSince = null
                state = LinkState.Connected
                continue
            }
            val now = System.nanoTime()
            val since = lostSince ?: now.also { lostSince = it }
            state = LinkState.Lost
            if (now - since > TimeUnit.MILLISECONDS.toNanos(timing.lostTimeoutMs)) return Signal.RECONNECT
        }
    }

    private interface LinkEndpoint {
        fun bind(node: RosNode)
        fun unbind()

        /** リンクごと終わるとき。もう使われない。 */
        fun stop()
    }

    private inner class LinkSubscription(
        private val topic: String, private val type: RosType, private val qos: Qos,
        private val onPayload: (ByteArray) -> Unit,
    ) : LinkEndpoint, AutoCloseable {
        private var current: AutoCloseable? = null // lockで守る

        override fun bind(node: RosNode) {
            current = node.createSubscription(topic, type, qos, onPayload)
        }

        override fun unbind() {
            current = null // 中身はノードが閉じる
        }

        override fun stop() = Unit

        override fun close() = synchronized(lock) {
            endpoints -= this
            current?.close()
            current = null
        }
    }

    private inner class LinkPublisher<M : RosMessage>(
        private val topic: String, private val type: RosType, private val qos: Qos, queueSize: Int,
    ) : MessagePublisher<M>, LinkEndpoint {
        private var current: RosPublisher<M>? = null // このオブジェクトのロックで守る
        private var latched: M? = null // 同上
        @Volatile private var closed = false
        private val published = AtomicLong()
        private val dropped = AtomicLong()

        private val queue = if (queueSize > 0) ArrayBlockingQueue<M>(queueSize) else null
        private val sender = queue?.let {
            thread(name = "pub $topic", isDaemon = true) {
                try {
                    while (true) deliver(it.take())
                } catch (_: InterruptedException) {
                    // stopSenderで終わる
                }
            }
        }

        override fun publish(message: M) {
            if (closed) return
            if (queue == null) return deliver(message)
            while (!queue.offer(message)) {
                if (queue.poll() != null) dropped.incrementAndGet()
            }
        }

        @Synchronized
        private fun deliver(message: M) {
            if (closed) return
            if (qos.transientLocal) latched = message
            val publisher = current
            if (publisher != null) send(publisher, message) else if (!qos.transientLocal) dropped.incrementAndGet()
        }

        @Synchronized
        override fun bind(node: RosNode) {
            val publisher = node.createPublisher<M>(topic, type, qos)
            current = publisher
            latched?.let { send(publisher, it) }
        }

        @Synchronized
        override fun unbind() {
            current = null // 中身はノードが閉じる
        }

        override fun stop() {
            closed = true
            sender?.interrupt()
        }

        fun stats() = TopicStats(RosNames.resolve(namespace, topic), published.get(), dropped.get())

        private fun send(publisher: RosPublisher<M>, message: M) {
            try {
                publisher.publish(message)
                published.incrementAndGet()
            } catch (_: Exception) {
                dropped.incrementAndGet() // 切断はwatchが見つけて直すので、ここでは数えるだけ
            }
        }

        override fun close() {
            synchronized(lock) { endpoints -= this }
            stop()
            synchronized(this) {
                current?.close()
                current = null
            }
        }
    }
}
