package phoneros2.app

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
) {
    val effectiveNamespace: String get() = namespace.ifEmpty { "/phone/$deviceName" }

    /** 使えない理由。空なら使える。 */
    fun problems(): List<String> = buildList {
        if (!ZenohTransport.isValidEndpoint(router)) add("ルータは tcp/192.168.1.10:7447 の形で書いてください")
        if (domainId !in 0..232) add("domain IDは0から232までです")
        if (!RosNames.isValidSegment(deviceName)) add("端末名に使えるのは英数字と_で、先頭は数字以外です")
        if (namespace.isNotEmpty() && !RosNames.isValidNamespace(namespace)) add("名前空間は /robot1 の形で書いてください")
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun fromJson(text: String): Settings? = try {
            json.decodeFromString(serializer(), text)
        } catch (_: SerializationException) {
            null
        }
    }
}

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
