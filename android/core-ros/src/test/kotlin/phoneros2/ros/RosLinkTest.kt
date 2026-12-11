package phoneros2.ros

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import phoneros2.cdr.StringMsg
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

class RosLinkTest {
    private val transports = CopyOnWriteArrayList<RecordingTransport>()
    private val states = CopyOnWriteArrayList<LinkState>()
    @Volatile private var routerIsUp = true

    private val link = RosLink(
        "/phone/a", "phone_sensor_node", domainId = 0, clockNanos = { 0 },
        openTransport = {
            if (!routerIsUp) throw IOException("refused")
            RecordingTransport().also { transports += it }
        },
        onState = { states += it },
        timing = RosLink.Timing(retryMs = 20, pollMs = 10, lostTimeoutMs = 100))

    @AfterEach
    fun close() = link.close()

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "時間切れ: $what（状態: $states）" }
            Thread.sleep(2)
        }
    }

    private fun texts(t: RecordingTransport) = t.sent.map { it.payload.decodeToString(8, it.payload.size - 1) }

    @Test
    fun `publishers created before and after connecting both work`() {
        val early = link.publisher<StringMsg>("early", StringMsg.TYPE)
        link.start()
        await("接続") { link.state == LinkState.Connected }
        val late = link.publisher<StringMsg>("late", StringMsg.TYPE)
        early.publish(StringMsg("e"))
        late.publish(StringMsg("l"))
        assertEquals(listOf("e", "l"), texts(transports.single()))
        assertEquals(TopicStats("/phone/a/early", published = 1, dropped = 0), link.stats()[0])
    }

    @Test
    fun `messages published while offline are dropped and counted`() {
        val pub = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        pub.publish(StringMsg("lost"))
        link.start()
        await("接続") { link.state == LinkState.Connected }
        pub.publish(StringMsg("sent"))
        assertEquals(listOf("sent"), texts(transports.single()))
        assertEquals(TopicStats("/phone/a/chatter", published = 1, dropped = 1), link.stats().single())
    }

    @Test
    fun `keeps trying until the router is up and reports why it failed`() {
        routerIsUp = false
        link.start()
        await("失敗の通知") { link.state is LinkState.Retrying }
        assertEquals(LinkState.Retrying("refused"), link.state)
        routerIsUp = true
        await("接続") { link.state == LinkState.Connected }
    }

    @Test
    fun `a short interruption keeps the same session`() {
        link.start()
        await("接続") { link.state == LinkState.Connected }
        transports.single().isConnected = false
        await("切断の検出") { link.state == LinkState.Lost }
        transports.single().isConnected = true // Zenohが自分でつなぎ直した
        await("復帰") { link.state == LinkState.Connected }
        assertEquals(1, transports.size)
    }

    @Test
    fun `a long interruption opens a new session with the same publishers`() {
        val pub = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        link.start()
        await("接続") { link.state == LinkState.Connected }
        transports[0].isConnected = false
        await("開き直し") { transports.size == 2 && link.state == LinkState.Connected }
        assertTrue(transports[0].isClosed && transports[0].tokens.isEmpty())
        pub.publish(StringMsg("again"))
        assertEquals(listOf("again"), texts(transports[1]))
    }

    @Test
    fun `the connect hook runs before anything is declared and is closed with its session`() {
        val declaredWhenCalled = CopyOnWriteArrayList<Int>()
        val closedHooks = CopyOnWriteArrayList<RosTransport>()
        val hooked = RosLink(
            "/phone/a", "phone_sensor_node", domainId = 0, clockNanos = { 0 },
            openTransport = { RecordingTransport().also { transports += it } },
            timing = RosLink.Timing(retryMs = 20, pollMs = 10, lostTimeoutMs = 100),
            onConnected = { transport ->
                val recording = transport as RecordingTransport
                declaredWhenCalled += recording.tokens.size + recording.publishers.size
                AutoCloseable { closedHooks += transport }
            })
        hooked.use {
            hooked.publisher<StringMsg>("chatter", StringMsg.TYPE)
            hooked.start()
            await("接続") { hooked.state == LinkState.Connected }
            hooked.reconnect()
            await("開き直し") { transports.size == 2 && hooked.state == LinkState.Connected }
            assertEquals(listOf(transports[0]), closedHooks.toList())
        }
        assertEquals(listOf(0, 0), declaredWhenCalled.toList())
        assertEquals(transports.toList(), closedHooks.toList())
    }

    @Test
    fun `a network change while connecting is not lost`() {
        lateinit var hooked: RosLink
        var first = true
        hooked = RosLink(
            "/phone/a", "phone_sensor_node", domainId = 0, clockNanos = { 0 },
            openTransport = { RecordingTransport().also { transports += it } },
            timing = RosLink.Timing(retryMs = 20, pollMs = 10, lostTimeoutMs = 100),
            onConnected = {
                if (first) { // 1本目を開いている間に、Wi-FiからLTEに替わった
                    first = false
                    hooked.reconnect()
                }
                null
            })
        hooked.use {
            hooked.start()
            await("開き直し") { transports.size == 2 && hooked.state == LinkState.Connected }
        }
    }

    @Test
    fun `a failing connect hook does not keep the link from connecting`() {
        val hooked = RosLink(
            "/phone/a", "phone_sensor_node", domainId = 0, clockNanos = { 0 },
            openTransport = { RecordingTransport().also { transports += it } },
            timing = RosLink.Timing(retryMs = 20, pollMs = 10, lostTimeoutMs = 100),
            onConnected = { throw IllegalStateException("probe failed") })
        hooked.use {
            hooked.start()
            await("接続") { hooked.state == LinkState.Connected }
        }
    }

    @Test
    fun `reconnect opens a new session even while connected`() {
        link.start()
        await("接続") { link.state == LinkState.Connected }
        link.reconnect()
        await("開き直し") { transports.size == 2 && link.state == LinkState.Connected }
        assertTrue(transports[0].isClosed)
    }

    @Test
    fun `the last transient local message is sent again in every new session`() {
        val tf = link.publisher<StringMsg>("/tf_static", StringMsg.TYPE, Qos.STATIC_TF)
        tf.publish(StringMsg("old"))
        tf.publish(StringMsg("new")) // まだつながっていないが、捨ててはいけない
        link.start()
        await("接続") { link.state == LinkState.Connected }
        link.reconnect()
        await("開き直し") { transports.size == 2 && link.state == LinkState.Connected }
        assertEquals(listOf(listOf("new"), listOf("new")), transports.map(::texts))
    }

    @Test
    fun `closing a publisher withdraws it and it stays away after a reconnect`() {
        val pub = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        link.start()
        await("接続") { link.state == LinkState.Connected }
        pub.close()
        pub.publish(StringMsg("late"))
        assertTrue(transports[0].publishers.isEmpty() && transports[0].sent.isEmpty())
        link.reconnect()
        await("開き直し") { transports.size == 2 && link.state == LinkState.Connected }
        assertTrue(transports[1].publishers.isEmpty())
    }

    @Test
    fun `close withdraws everything and ends in the stopped state`() {
        link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        link.start()
        await("接続") { link.state == LinkState.Connected }
        link.close()
        assertTrue(transports.single().isClosed && transports.single().tokens.isEmpty())
        assertEquals(LinkState.Stopped, states.last())
    }

    @Test
    fun `a send error does not reach the sensor and counts as dropped`() {
        val pub = link.publisher<StringMsg>("chatter", StringMsg.TYPE)
        link.start()
        await("接続") { link.state == LinkState.Connected }
        transports.single().putError = IOException("broken")
        pub.publish(StringMsg("x"))
        assertEquals(TopicStats("/phone/a/chatter", published = 0, dropped = 1), link.stats().single())
    }

    @Test
    fun `a queued publisher never blocks the sensor and keeps the newest messages`() {
        val pub = link.publisher<StringMsg>("chatter", StringMsg.TYPE, queueSize = 3)
        link.start()
        await("接続") { link.state == LinkState.Connected }
        val gate = CountDownLatch(1)
        transports.single().putGate = gate // ネットワークが詰まった状態
        pub.publish(StringMsg("0"))
        await("送信スレッドが詰まる") { gate.count == 1L && transports.single().waiting }
        val started = System.nanoTime()
        (1..10).forEach { pub.publish(StringMsg("$it")) }
        assertTrue(System.nanoTime() - started < 500_000_000, "publishが待たされた")
        gate.countDown()
        await("送信") { transports.single().sent.size == 4 }
        assertEquals(listOf("0", "8", "9", "10"), texts(transports.single()))
        assertEquals(TopicStats("/phone/a/chatter", published = 4, dropped = 7), link.stats().single())
    }

    @Test
    fun `closing the link ends the sending threads`() {
        link.publisher<StringMsg>("queued", StringMsg.TYPE, queueSize = 3)
        fun senders() = Thread.getAllStackTraces().keys.count { it.name == "pub queued" }
        assertEquals(1, senders())
        link.start()
        link.close()
        await("スレッドの終了") { senders() == 0 }
    }

    @Test
    fun `a subscription receives messages and comes back after a reconnect`() {
        val received = CopyOnWriteArrayList<String>()
        link.subscribe("cmd/say", StringMsg.TYPE, StringMsg::read) { received += it.data }
        link.start()
        await("接続") { link.state == LinkState.Connected }
        val type = "std_msgs::msg::dds_::String_/${StringMsg.TYPE.hash}"
        assertEquals(
            "@ros2_lv/0/abc/0/1/MS/%/%phone%a/phone_sensor_node/%phone%a%cmd%say/$type/::,10:,:,:,,", transports[0].tokens[1])
        transports[0].deliver("0/phone/a/cmd/say/$type", StringMsg("こんにちは").toPayload())
        link.reconnect()
        await("開き直し") { transports.size == 2 && link.state == LinkState.Connected }
        assertTrue(transports[0].subscribers.isEmpty())
        transports[1].deliver("0/phone/a/cmd/say/$type", StringMsg("again").toPayload())
        assertEquals(listOf("こんにちは", "again"), received.toList())
    }

    @Test
    fun `a broken message or a failing handler does not stop the subscription`() {
        val received = CopyOnWriteArrayList<String>()
        link.subscribe("cmd/say", StringMsg.TYPE, StringMsg::read) {
            check(it.data != "bad")
            received += it.data
        }
        link.start()
        await("接続") { link.state == LinkState.Connected }
        val key = transports[0].subscribers.keys.single()
        transports[0].deliver(key, byteArrayOf(1, 2, 3))
        transports[0].deliver(key, StringMsg("bad").toPayload())
        transports[0].deliver(key, StringMsg("good").toPayload())
        assertEquals(listOf("good"), received.toList())
    }
}
