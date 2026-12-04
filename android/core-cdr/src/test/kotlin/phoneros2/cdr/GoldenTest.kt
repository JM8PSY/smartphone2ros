package phoneros2.cdr

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.io.File

/** goldenのmessageの値からメッセージを組み、キャプチャしたペイロードとバイト単位で比べる。 */
class GoldenTest {
    @ParameterizedTest
    @MethodSource("names")
    fun `serializes to exactly the captured payload`(name: String) {
        val golden = Golden(name)
        val message = builders.getValue(name)(golden.message)
        assertEquals(golden.payload, message.toPayload().toHexString())
    }

    @ParameterizedTest
    @MethodSource("names")
    fun `type name and hash match the captured key`(name: String) {
        val golden = Golden(name)
        val type = builders.getValue(name)(golden.message).type
        assertEquals(golden.rosType, type.name)
        assertEquals(golden.key.split("/").takeLast(2), listOf(type.ddsName, type.hash))
    }

    @Test
    fun `every golden file is covered`() {
        val files = File(checkNotNull(GoldenTest::class.java.getResource("/golden")).toURI())
            .listFiles { f -> f.extension == "json" }!!.map { it.nameWithoutExtension }
        assertEquals(files.toSortedSet(), builders.keys.toSortedSet())
    }

    companion object {
        private val builders: Map<String, (JsonObject) -> RosMessage> = mapOf(
            "talker_string" to { m -> StringMsg(m.text("data")) },
            "string" to { m -> StringMsg(m.text("data")) },
            "header" to { m -> m.toHeader() },
            "imu" to { m ->
                Imu(
                    m.header(),
                    m.obj("orientation").toQuaternion(), m.doubles("orientation_covariance"),
                    m.obj("angular_velocity").toVector3(), m.doubles("angular_velocity_covariance"),
                    m.obj("linear_acceleration").toVector3(), m.doubles("linear_acceleration_covariance"))
            },
            "nav_sat_fix" to { m ->
                NavSatFix(
                    m.header(), m.obj("status").int("status"), m.obj("status").int("service"),
                    m.double("latitude"), m.double("longitude"), m.double("altitude"),
                    m.doubles("position_covariance"), m.int("position_covariance_type"))
            },
            "compressed_image" to { m -> CompressedImage(m.header(), m.text("format"), m.bytes("data")) },
            "tf_static" to { m ->
                TFMessage(m.array("transforms").map { it.jsonObject }.map {
                    TransformStamped(
                        it.header(), it.text("child_frame_id"),
                        it.obj("transform").obj("translation").toVector3(),
                        it.obj("transform").obj("rotation").toQuaternion())
                })
            },
        )

        @JvmStatic
        fun names() = builders.keys.toList()
    }
}
