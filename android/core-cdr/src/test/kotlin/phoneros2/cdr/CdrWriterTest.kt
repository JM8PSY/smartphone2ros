package phoneros2.cdr

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CdrWriterTest {
    private fun hex(write: CdrWriter.() -> Unit): String =
        CdrWriter().apply(write).toByteArray().toHexString()

    @Test
    fun `starts with the little endian encapsulation header`() {
        assertEquals("00010000", hex { })
    }

    @Test
    fun `writes every primitive in little endian`() {
        assertEquals("00010000" + "ff", hex { int8(-1) })
        assertEquals("00010000" + "fe", hex { uint8(254) })
        assertEquals("00010000" + "01", hex { bool(true) })
        assertEquals("00010000" + "0201", hex { uint16(0x0102) })
        assertEquals("00010000" + "feffffff", hex { int32(-2) })
        assertEquals("00010000" + "ffffffff", hex { uint32(0xffffffffL) })
        assertEquals("00010000" + "0000c03f", hex { float32(1.5f) })
        assertEquals("00010000" + "000000000000f83f", hex { float64(1.5) })
    }

    @Test
    fun `aligns to the size of the type counting from just after the header`() {
        assertEquals("00010000" + "01" + "00" + "0200", hex { uint8(1); uint16(2) })
        assertEquals("00010000" + "01" + "000000" + "02000000", hex { uint8(1); uint32(2) })
        // ヘッダ（4バイト）を含めて数える実装だと、詰め物が3バイトになってしまう
        assertEquals("00010000" + "01" + "00000000000000" + "000000000000f83f", hex { uint8(1); float64(1.5) })
    }

    @Test
    fun `string length counts the terminating NUL and UTF-8 bytes`() {
        assertEquals("00010000" + "01000000" + "00", hex { string("") })
        assertEquals("00010000" + "04000000" + "e3818200", hex { string("あ") })
    }

    @Test
    fun `sequence has a count but a fixed array does not`() {
        assertEquals("00010000" + "02000000" + "0a0b", hex { byteSequence(byteArrayOf(10, 11)) })
        assertEquals("00010000" + "02000000" + "01000000" + "02000000", hex { sequence(listOf(1, 2)) { int32(it) } })
        assertEquals("00010000" + "000000000000f83f", hex { float64Array(doubleArrayOf(1.5), 1) })
        assertEquals(
            "00010000" + "01000000" + "00000000" + "000000000000f83f",
            hex { float64Sequence(doubleArrayOf(1.5)) })
    }

    @Test
    fun `grows beyond the initial capacity`() {
        val data = ByteArray(5000) { it.toByte() }
        val payload = CdrWriter(16).apply { byteSequence(data); uint32(7) }.toByteArray()
        assertEquals(4 + 4 + 5000 + 4, payload.size)
        assertEquals(data.toHexString(), payload.copyOfRange(8, 5008).toHexString())
    }

    @Test
    fun `rejects a fixed array of the wrong length`() {
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> { hex { float64Array(doubleArrayOf(1.0), 9) } }
    }
}
