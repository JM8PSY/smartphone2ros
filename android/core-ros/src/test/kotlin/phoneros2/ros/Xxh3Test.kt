package phoneros2.ros

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class Xxh3Test {
    /** 公式のxxhash（Python版）で作った値と比べる。データは `(i * 31 + 7) & 255` の並び。 */
    @Test
    fun `matches the reference implementation for every length class`() {
        val vectors = Json.parseToJsonElement(javaClass.getResource("/xxh3_128_vectors.json")!!.readText()).jsonArray
        val expected = vectors.associate {
            it.jsonObject.getValue("length").jsonPrimitive.int to it.jsonObject.getValue("gid").jsonPrimitive.content
        }
        val actual = expected.mapValues { (n, _) -> xxh3Hash128(ByteArray(n) { (it * 31 + 7).toByte() }).toHexString() }
        assertEquals(expected, actual)
    }

    @Test
    fun `short input is rejected instead of hashed wrongly`() {
        assertThrows<IllegalArgumentException> { xxh3Hash128(ByteArray(128)) }
    }
}
