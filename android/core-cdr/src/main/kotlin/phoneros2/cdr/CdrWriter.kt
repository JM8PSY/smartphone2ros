package phoneros2.cdr

/**
 * CDR（XCDR1、リトルエンディアン）でバイト列を組み立てる。仕様は docs/protocol-notes.md の6章。
 *
 * アラインメントは4バイトのヘッダの直後を0として数え、詰め物は0で埋める。
 */
class CdrWriter(initialCapacity: Int = 512) {
    private var buffer = ByteArray(maxOf(initialCapacity, HEADER_SIZE))
    private var position = HEADER_SIZE

    init {
        buffer[1] = 1 // 00 01 00 00 = CDR_LE
    }

    fun int8(value: Int) = put(value.toLong(), 1)
    fun uint8(value: Int) = put(value.toLong(), 1)
    fun bool(value: Boolean) = put(if (value) 1 else 0, 1)
    fun int16(value: Int) = put(value.toLong(), 2)
    fun uint16(value: Int) = put(value.toLong(), 2)
    fun int32(value: Int) = put(value.toLong(), 4)
    fun uint32(value: Long) = put(value, 4)
    fun int64(value: Long) = put(value, 8)
    fun float32(value: Float) = put(value.toRawBits().toLong(), 4)
    fun float64(value: Double) = put(value.toRawBits(), 8)

    fun string(value: String) {
        val bytes = value.encodeToByteArray()
        uint32(bytes.size + 1L) // 終端のNULを含む
        raw(bytes)
        uint8(0)
    }

    /** uint8[]。 */
    fun byteSequence(value: ByteArray) {
        uint32(value.size.toLong())
        raw(value)
    }

    /** float32[]。 */
    fun float32Sequence(value: FloatArray) {
        uint32(value.size.toLong())
        value.forEach(::float32)
    }

    /** float64[]。 */
    fun float64Sequence(value: DoubleArray) {
        uint32(value.size.toLong())
        value.forEach(::float64)
    }

    /** float64[size]。固定長なので要素数は書かない。 */
    fun float64Array(value: DoubleArray, size: Int) {
        require(value.size == size) { "float64[$size]に${value.size}個の値が渡された" }
        value.forEach(::float64)
    }

    inline fun <T> sequence(items: Collection<T>, write: CdrWriter.(T) -> Unit) {
        uint32(items.size.toLong())
        items.forEach { write(it) }
    }

    fun toByteArray(): ByteArray = buffer.copyOf(position)

    private fun put(value: Long, size: Int) {
        val padding = -(position - HEADER_SIZE) and (size - 1)
        ensure(padding + size)
        position += padding // 確保したばかりの領域は0なので、詰め物は書かなくてよい
        for (i in 0 until size) buffer[position++] = (value ushr (8 * i)).toByte()
    }

    private fun raw(bytes: ByteArray) {
        ensure(bytes.size)
        bytes.copyInto(buffer, position)
        position += bytes.size
    }

    private fun ensure(extra: Int) {
        val needed = position + extra
        if (needed > buffer.size) buffer = buffer.copyOf(maxOf(needed, buffer.size * 2))
    }

    companion object {
        const val HEADER_SIZE = 4
    }
}
