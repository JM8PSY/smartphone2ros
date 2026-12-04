package phoneros2.sensors

import java.io.IOException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** 開いているシリアルポート。抜かれたら、読み書きが[IOException]になる。 */
interface SerialConnection : AutoCloseable {
    /** 少しだけ待って、届いた分を返す。なければ空。 */
    fun read(): ByteArray
    fun write(data: ByteArray)
}

/**
 * シリアルポートとの中継。抜かれたら、また挿されるのを待つ。
 *
 * [open]は、つなぐ相手がいなければnullを返す。つながっていない間に[send]されたものは捨てる。
 */
class SerialBridge(
    private val open: () -> SerialConnection?, private val onReceived: (ByteArray) -> Unit, private val retryMs: Long = 1000,
) : AutoCloseable {
    private val outgoing = ArrayBlockingQueue<ByteArray>(QUEUE)
    @Volatile private var connection: SerialConnection? = null
    @Volatile private var closed = false

    val isConnected: Boolean get() = connection != null

    private val reader = thread(name = "serial-rx", isDaemon = true) { readLoop() }
    private val writer = thread(name = "serial-tx", isDaemon = true) { writeLoop() }

    /** 待たずに戻る。送りきれないほどたまったら、新しいものから捨てる（バイト列の途中が抜けるよりよい）。 */
    fun send(data: ByteArray): Boolean = isConnected && outgoing.offer(data)

    private fun readLoop() {
        while (!closed) {
            try {
                val port = open()
                if (port == null) {
                    Thread.sleep(retryMs)
                    continue
                }
                port.use { readUntilUnplugged(it) }
            } catch (_: InterruptedException) {
                // closeで止められた
            } catch (_: Exception) {
                // 抜かれた、使用中、出せないボーレートなど。どれも、直されるのを待つ
                sleepQuietly()
            }
        }
    }

    private fun readUntilUnplugged(port: SerialConnection) {
        outgoing.clear()
        connection = port
        try {
            while (!closed) port.read().let { if (it.isNotEmpty()) onReceived(it) }
        } finally {
            connection = null
        }
    }

    private fun writeLoop() {
        while (!closed) {
            val data = outgoing.poll(100, TimeUnit.MILLISECONDS) ?: continue
            try {
                connection?.write(data)
            } catch (_: IOException) {
                // 抜かれた。読む側が見つけて、開き直す
            }
        }
    }

    private fun sleepQuietly() = try {
        Thread.sleep(retryMs)
    } catch (_: InterruptedException) {
    }

    override fun close() {
        closed = true
        reader.interrupt()
        reader.join(1000)
        writer.join(1000)
    }

    private companion object {
        const val QUEUE = 100
    }
}
