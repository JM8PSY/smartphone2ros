package phoneros2.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import phoneros2.ros.RosNames
import phoneros2.ros.ZenohTransport

/** アプリの設定。保存にもQRコードにも、このJSONをそのまま使う。 */
@Serializable
data class Settings(
    /** PCのZenohルータ。`tcp/192.168.1.10:7447` の形。 */
    val router: String = "",
    val domainId: Int = 0,
    /** トピックの名前空間とframe_idの接頭辞になる。 */
    val deviceName: String = "phone",
    /** 空なら `/phone/<端末名>`。 */
    val namespace: String = "",
    val imu: SensorConfig = SensorConfig(true, 200.0),
    val imuVariance: ImuVarianceConfig = ImuVarianceConfig(),
    val mag: SensorConfig = SensorConfig(true, 50.0),
    val pressure: SensorConfig = SensorConfig(true, 10.0),
    val illuminance: SensorConfig = SensorConfig(true, 5.0),
    val gnss: SensorConfig = SensorConfig(true, 1.0),
) {
    val effectiveNamespace: String get() = namespace.ifEmpty { "/phone/$deviceName" }

    /** 使えない理由。空なら使える。 */
    fun problems(): List<String> = buildList {
        if (!ZenohTransport.isValidEndpoint(router)) add("ルータは tcp/192.168.1.10:7447 の形で書いてください")
        if (domainId !in 0..232) add("domain IDは0から232までです")
        if (!RosNames.isValidSegment(deviceName)) add("端末名に使えるのは英数字と_で、先頭は数字以外です")
        if (namespace.isNotEmpty() && !RosNames.isValidNamespace(namespace)) add("名前空間は /robot1 の形で書いてください")
        checkRate("IMU", imu, 500.0)
        checkRate("磁気", mag, 100.0)
        checkRate("気圧", pressure, 100.0)
        checkRate("照度", illuminance, 50.0)
        checkRate("GNSS", gnss, 10.0)
    }

    private fun MutableList<String>.checkRate(label: String, config: SensorConfig, max: Double) {
        if (config.enabled && config.rateHz !in 0.1..max) add("${label}のレートは0.1から${max.toInt()}Hzまでです")
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    /** JSONに書いてある項目だけを上書きする。読めないJSONならnull。 */
    fun merge(text: String): Settings? = try {
        val current = json.encodeToJsonElement(serializer(), this).jsonObject
        json.decodeFromJsonElement(serializer(), current.overwrittenBy(json.parseToJsonElement(text).jsonObject))
    } catch (_: IllegalArgumentException) { // SerializationExceptionを含む
        null
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun fromJson(text: String): Settings? = Settings().merge(text)

        private fun JsonObject.overwrittenBy(other: JsonObject): JsonObject = JsonObject(this + other.mapValues { (key, value) ->
            val mine = this[key]
            if (mine is JsonObject && value is JsonObject) mine.overwrittenBy(value) else value
        })
    }
}

@Serializable
data class SensorConfig(val enabled: Boolean, val rateHz: Double)

/** Imuの共分散の対角成分（標準偏差の2乗）。 */
@Serializable
data class ImuVarianceConfig(
    val orientation: Double = 2.5e-3,
    val angularVelocity: Double = 2.5e-5,
    val linearAcceleration: Double = 2.5e-3,
)

/** 機種名から、ROS 2の名前に使える端末名を作る。`Pixel 7a` は `pixel7a` になる。 */
fun deviceNameFromModel(model: String): String {
    val name = model.lowercase().replace('-', '_').filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }
        .replace(Regex("_+"), "_").trim('_')
    return when {
        name.isEmpty() -> "phone"
        name[0].isDigit() -> "phone_$name"
        else -> name
    }
}
