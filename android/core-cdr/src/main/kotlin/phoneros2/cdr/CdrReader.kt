package phoneros2.cdr

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * [CdrWriter]の逆。ネットワークから届いたものを読むので、長さは必ず残りのバイト数と比べてから使う。
 * 正しくないデータは[IllegalArgumentException]にする。
 */
class CdrReader(payload: ByteArray) {
    private val buffer: ByteBuffer

    init {
        require(payload.size >= HEADER_SIZE && payload[0].toInt() == 0 && payload[1].toInt() == 1) { "CDR_LEではない" }
        // ヘッダの直後を位置0とする。アラインメントの数え方がCdrWriterとそろう
        buffer = ByteBuffer.wrap(payload, HEADER_SIZE, payload.size - HEADER_SIZE).slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    fun bool(): Boolean = uint8() != 0
    fun uint8(): Int = read(1) { get().toInt() and 0xff }
    fun int32(): Int = read(4) { int }
    fun uint32(): Long = int32().toLong() and 0xffffffffL

    fun string(): String {
        val bytes = bytes(uint32())
        val length = if (bytes.lastOrNull() == 0.toByte()) bytes.size - 1 else bytes.size
        return bytes.decodeToString(0, length)
    }

    /** uint8[]。 */
    fun byteSequence(): ByteArray = bytes(uint32())

    inline fun <T> sequence(read: CdrReader.() -> T): List<T> {
        val count = uint32()
        requireRemaining(count) // 要素は1バイト以上ある
        return List(count.toInt()) { read() }
    }

    @PublishedApi
    internal fun requireRemaining(size: Long) =
        require(size <= buffer.remaining()) { "長さ${size}に対して、残りが${buffer.remaining()}バイトしかない" }

    private fun bytes(size: Long): ByteArray {
        requireRemaining(size)
        return ByteArray(size.toInt()).also(buffer::get)
    }

    private inline fun <T> read(size: Int, take: ByteBuffer.() -> T): T {
        val aligned = (buffer.position() + size - 1) and (size - 1).inv()
        require(aligned + size <= buffer.limit()) { "データが途中で終わっている" }
        buffer.position(aligned)
        return buffer.take()
    }

    private companion object {
        const val HEADER_SIZE = 4
    }
}
