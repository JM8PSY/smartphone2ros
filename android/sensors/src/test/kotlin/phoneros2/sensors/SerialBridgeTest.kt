package phoneros2.sensors

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class SerialBridgeTest {
    private class FakePort : SerialConnection {
        val incoming = LinkedBlockingQueue<ByteArray>()
        val written = CopyOnWriteArrayList<String>()
        @Volatile var unplugged = false
        @Volatile var closed = false

        override fun read(): ByteArray {
            if (unplugged) throw IOException("抜かれた")
            return incoming.poll(5, TimeUnit.MILLISECONDS) ?: ByteArray(0)
        }

        override fun write(data: ByteArray) {
            if (unplugged) throw IOException("抜かれた")
            written += data.decodeToString()
        }

        override fun close() {
            closed = true
        }
    }

    @Volatile private var plugged: FakePort? = FakePort()
    private val received = CopyOnWriteArrayList<String>()
    private val bridge = SerialBridge(open = { plugged }, onReceived = { received += it.decodeToString() }, retryMs = 10)

    @AfterEach
    fun close() = bridge.close()

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "時間切れ: $what" }
            Thread.sleep(2)
        }
    }

    @Test
    fun `forwards both directions in order and skips empty reads`() {
        val port = plugged!!
        await("開く") { bridge.isConnected }
        port.incoming += "hello".encodeToByteArray()
        port.incoming += "world".encodeToByteArray()
        await("受信") { received.size == 2 }
        assertEquals(listOf("hello", "world"), received.toList())
        repeat(20) { bridge.send("$it".encodeToByteArray()) }
        await("送信") { port.written.size == 20 }
        assertEquals((0 until 20).map(Int::toString), port.written.toList())
    }

    @Test
    fun `picks up the cable when it is plugged in again`() {
        val first = plugged!!
        await("開く") { bridge.isConnected }
        plugged = null
        first.unplugged = true
        await("切断の検出") { first.closed && !bridge.isConnected }
        bridge.send("失われる".encodeToByteArray()) // つながっていない間の送信は、捨てるだけ
        val second = FakePort().also { plugged = it }
        await("開き直し") { bridge.isConnected }
        bridge.send("届く".encodeToByteArray())
        await("送信") { second.written.isNotEmpty() }
        assertEquals(listOf("届く"), second.written.toList())
    }

    @Test
    fun `a failure while opening is retried whatever it is`() {
        // 出せないボーレートなどでは、IOException以外が飛んでくる
        val failures = ArrayDeque(listOf(IOException("使用中"), UnsupportedOperationException("ボーレート"), SecurityException("許可")))
        val flaky = SerialBridge(
            open = { failures.removeFirstOrNull()?.let { throw it } ?: FakePort() }, onReceived = {}, retryMs = 5)
        await("開く") { flaky.isConnected }
        flaky.close()
    }

    @Test
    fun `close releases the port`() {
        val port = plugged!!
        await("開く") { bridge.isConnected }
        bridge.close()
        await("閉じる") { port.closed }
        assertTrue(!bridge.isConnected)
    }
}
