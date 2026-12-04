package phoneros2.cdr

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** 本物のrmw_zenohノードからキャプチャしたgolden（docs/protocol-notes.md）。 */
class Golden(name: String) {
    private val json = Json.parseToJsonElement(
        checkNotNull(Golden::class.java.getResource("/golden/$name.json")) { "golden/$name.json がない" }.readText()
    ).jsonObject
    val rosType = json.text("ros_type")
    val key = json.text("key")
    val payload = json.text("payload")
    val message = json.obj("message")
}

fun JsonObject.text(name: String): String = getValue(name).jsonPrimitive.content
fun JsonObject.int(name: String): Int = getValue(name).jsonPrimitive.int
fun JsonObject.long(name: String): Long = getValue(name).jsonPrimitive.long
fun JsonObject.double(name: String): Double = getValue(name).jsonPrimitive.double
fun JsonObject.obj(name: String): JsonObject = getValue(name).jsonObject
fun JsonObject.float(name: String): Float = getValue(name).jsonPrimitive.float
fun JsonObject.floats(name: String): FloatArray = array(name).map { it.jsonPrimitive.float }.toFloatArray()
fun JsonObject.array(name: String): JsonArray = getValue(name).jsonArray
fun JsonObject.doubles(name: String): DoubleArray = array(name).map { it.jsonPrimitive.double }.toDoubleArray()
fun JsonObject.bytes(name: String): ByteArray = array(name).map { it.jsonPrimitive.int.toByte() }.toByteArray()
fun JsonObject.header(): Header = obj("header").toHeader()
fun JsonObject.toTime(): Time = Time(int("sec"), long("nanosec"))
fun JsonObject.toHeader(): Header = Header(obj("stamp").toTime(), text("frame_id"))
fun JsonObject.toVector3() = Vector3(double("x"), double("y"), double("z"))
fun JsonObject.toQuaternion() = Quaternion(double("x"), double("y"), double("z"), double("w"))
fun JsonObject.toPose() = Pose(obj("position").toVector3(), obj("orientation").toQuaternion())
fun JsonObject.toTwistWithCovariance() = TwistWithCovariance(
    obj("twist").obj("linear").toVector3(), obj("twist").obj("angular").toVector3(), doubles("covariance"))
