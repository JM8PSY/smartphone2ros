package phoneros2.ros

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import phoneros2.cdr.CdrWriter
import phoneros2.cdr.RosMessage
import phoneros2.cdr.RosType

/** core-cdrのテストと同じgoldenのうち、通信まわりの項目。 */
class Golden(val name: String) {
    private val json = Json.parseToJsonElement(
        Golden::class.java.getResource("/golden/$name.json")!!.readText()) as JsonObject
    val key = text("key")
    val nodeLiveliness = text("node_liveliness")
    val liveliness = text("liveliness")
    val attachment = text("attachment")
    val payload = text("payload")
    val hasAdvancedPublisher = (json.getValue("adv_liveliness") as JsonArray).isNotEmpty()
    val type = RosType(text("ros_type"), key.substringAfterLast("/"))

    /** tokenの中の値。順番は docs/protocol-notes.md の4章。 */
    private val fields = liveliness.split("/")
    val sessionId = fields[2]
    val nodeId = fields[3].toInt()
    val entityId = fields[4].toInt()
    val namespace = fields[7].replace("%", "/")
    val nodeName = fields[8]
    val topic = fields[9].replace("%", "/")
    val qosToken = fields[12]

    private fun text(name: String) = json.getValue(name).jsonPrimitive.content

    companion object {
        val ALL = listOf(
            "talker_string", "string", "header", "imu", "nav_sat_fix", "compressed_image", "tf_static",
        ).map(::Golden)
    }

    override fun toString() = name
}

/** 中身を持たないメッセージ。 */
class EmptyMsg(override val type: RosType) : RosMessage {
    override fun write(w: CdrWriter) {}
}
