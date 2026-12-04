package phoneros2.ros

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import phoneros2.cdr.StringMsg
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class RosNodeTest {
    private val transport = RecordingTransport()
    private fun node(now: () -> Long = { 0 }) =
        RosNode(transport, "/phone/pixel7a", "phone_sensor_node", domainId = 3, clockNanos = now)

    @Test
    fun `node announces itself and withdraws when closed`() {
        val node = node()
        assertEquals(listOf("@ros2_lv/3/abc/0/0/NN/%/%phone%pixel7a/phone_sensor_node"), transport.tokens)
        node.close()
        assertEquals(emptyList<String>(), transport.tokens)
    }

    @Test
    fun `publisher announces itself with a distinct entity id and the topic key`() {
        val node = node()
        node.createPublisher<StringMsg>("chatter", StringMsg.TYPE)
        node.createPublisher<StringMsg>("/other", StringMsg.TYPE, Qos.SENSOR_DATA)
        val type = "std_msgs::msg::dds_::String_/${StringMsg.TYPE.hash}"
        assertEquals(
            listOf(
                "@ros2_lv/3/abc/0/1/MP/%/%phone%pixel7a/phone_sensor_node/%phone%pixel7a%chatter/$type/::,10:,:,:,,",
                "@ros2_lv/3/abc/0/2/MP/%/%phone%pixel7a/phone_sensor_node/%other/$type/2::,5:,:,:,,"),
            transport.tokens.drop(1))
        assertEquals(listOf("3/phone/pixel7a/chatter/$type", "3/other/$type"), transport.publishers)
    }

    @Test
    fun `publish attaches a sequence number from 1, the send time and the gid`() {
        val node = node(now = { 1_700_000_000_123_456_789 })
        val pub = node.createPublisher<StringMsg>("chatter", StringMsg.TYPE)
        pub.publish(StringMsg("a"))
        pub.publish(StringMsg("b"))
        val (first, second) = transport.sent
        assertEquals(StringMsg("a").toPayload().toHexString(), first.payload.toHexString())
        val gid = RmwZenoh.gid(transport.tokens.last())
        assertEquals(RmwZenoh.attachment(1, 1_700_000_000_123_456_789, gid).toHexString(), first.attachment.toHexString())
        assertEquals(RmwZenoh.attachment(2, 1_700_000_000_123_456_789, gid).toHexString(), second.attachment.toHexString())
    }

    @Test
    fun `sequence numbers stay in order when several threads publish`() {
        val pub = node().createPublisher<StringMsg>("chatter", StringMsg.TYPE)
        (1..4).map { thread { repeat(500) { pub.publish(StringMsg("x")) } } }.forEach { it.join() }
        val sequence = transport.sent.map { ByteBuffer.wrap(it.attachment).order(ByteOrder.LITTLE_ENDIAN).getLong(0) }
        assertEquals((1L..2000L).toList(), sequence)
    }

    @Test
    fun `closing the node closes its publishers and publishing afterwards is harmless`() {
        val node = node()
        val pub = node.createPublisher<StringMsg>("chatter", StringMsg.TYPE)
        node.close()
        node.close()
        pub.publish(StringMsg("late"))
        assertTrue(transport.tokens.isEmpty() && transport.publishers.isEmpty() && transport.sent.isEmpty())
    }

    @Test
    fun `invalid names are refused`() {
        assertThrows<IllegalArgumentException> { RosNode(transport, "phone", "n", 0) { 0 } }
        assertThrows<IllegalArgumentException> { RosNode(transport, "/phone", "bad name", 0) { 0 } }
        assertThrows<IllegalArgumentException> { node().createPublisher<StringMsg>("a%b", StringMsg.TYPE) }
    }
}

/** 宣言されているものと送られたものを記録するだけの通信路。 */
class RecordingTransport : RosTransport {
    class Sent(val key: String, val payload: ByteArray, val attachment: ByteArray)

    val tokens = CopyOnWriteArrayList<String>()
    val publishers = CopyOnWriteArrayList<String>()
    val sent = CopyOnWriteArrayList<Sent>()
    val subscribers = ConcurrentHashMap<String, (ByteArray) -> Unit>()
    @Volatile override var isConnected = true
    @Volatile var isClosed = false
    @Volatile var putError: Exception? = null
    @Volatile var putGate: CountDownLatch? = null
    @Volatile var waiting = false

    override val sessionId = "abc"
    override fun declareToken(key: String): AutoCloseable {
        tokens += key
        return AutoCloseable { tokens -= key }
    }

    override fun declarePublisher(key: String, qos: Qos): TransportPublisher {
        publishers += key
        return object : TransportPublisher {
            override fun put(payload: ByteArray, attachment: ByteArray) {
                putError?.let { throw it }
                putGate?.let {
                    waiting = true
                    it.await()
                }
                sent += Sent(key, payload, attachment)
            }

            override fun close() {
                publishers -= key
            }
        }
    }

    override fun declareSubscriber(key: String, onPayload: (ByteArray) -> Unit): AutoCloseable {
        subscribers[key] = onPayload
        return AutoCloseable { subscribers -= key }
    }

    fun deliver(key: String, payload: ByteArray) = subscribers.getValue(key)(payload)

    override fun close() {
        isClosed = true
    }
}
