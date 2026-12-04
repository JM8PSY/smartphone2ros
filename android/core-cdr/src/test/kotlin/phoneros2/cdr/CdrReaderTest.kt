package phoneros2.cdr

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CdrReaderTest {
    private fun reader(hex: String) = CdrReader(hex.hexToByteArray())

    @Test
    fun `reads the captured messages that the phone receives`() {
        assertEquals(Golden("string").message.text("data"), StringMsg.read(reader(Golden("string").payload)).data)
        assertEquals(true, BoolMsg.read(reader(Golden("bool").payload)).data)
        assertEquals(Golden("int32").message.int("data"), Int32Msg.read(reader(Golden("int32").payload)).data)
        val bytes = UInt8MultiArray.read(reader(Golden("u_int8_multi_array").payload))
        assertArrayEquals(Golden("u_int8_multi_array").message.bytes("data"), bytes.data)
        assertEquals("bytes", bytes.layout.single().label)
        assertEquals(1, bytes.dataOffset)
    }

    @Test
    fun `garbage in the padding is skipped`() {
        // 本物のノードは、詰め物を初期化しない
        assertEquals(7L, reader("00010000" + "01" + "abcdef" + "07000000").apply { uint8() }.uint32())
    }

    @Test
    fun `truncated or hostile input is refused instead of exhausting memory`() {
        assertThrows<IllegalArgumentException> { StringMsg.read(reader("00010000" + "ffffff7f" + "41")) }
        assertThrows<IllegalArgumentException> { StringMsg.read(reader("00010000" + "05000000" + "4142")) }
        assertThrows<IllegalArgumentException> { UInt8MultiArray.read(reader("00010000" + "ffffffff")) }
        assertThrows<IllegalArgumentException> { Int32Msg.read(reader("000100")) }
    }

    @Test
    fun `other encodings are refused`() {
        assertThrows<IllegalArgumentException> { reader("00000000" + "00000001") } // ビッグエンディアン
    }

    @Test
    fun `a string without the terminating NUL is still read`() {
        assertEquals("", StringMsg.read(reader("00010000" + "00000000")).data)
    }
}
