package phoneros2.ros

import phoneros2.cdr.RosType
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** スマホが使うQoS。[token]は本物のノードからキャプチャした文字列（docs/protocol-notes.md 4章）。 */
enum class Qos(val token: String, val depth: Int, val reliable: Boolean, val transientLocal: Boolean) {
    /** RELIABLE、VOLATILE、深さ10。 */
    DEFAULT("::,10:,:,:,,", 10, true, false),

    /** BEST_EFFORT、VOLATILE、深さ5。 */
    SENSOR_DATA("2::,5:,:,:,,", 5, false, false),

    /** RELIABLE、TRANSIENT_LOCAL、深さ1。後から購読した側にも最後の1つが届く。 */
    STATIC_TF(":1:,1:,:,:,,", 1, true, true),
}

enum class EndpointKind(internal val code: String) { PUBLISHER("MP"), SUBSCRIPTION("MS") }

/** rmw_zenohの通信仕様のうち、文字列とバイト列の組み立て。仕様が変わったときに直すのはここだけにする。 */
object RmwZenoh {
    private const val LIVELINESS_PREFIX = "@ros2_lv"
    private const val ENCLAVE = "%"
    private const val GID_SIZE = 16

    fun topicKey(domainId: Int, topic: String, type: RosType): String =
        "$domainId/${topic.removePrefix("/")}/${type.ddsName}/${type.hash}"

    fun nodeToken(domainId: Int, sessionId: String, nodeId: Int, namespace: String, nodeName: String): String =
        "$LIVELINESS_PREFIX/$domainId/$sessionId/$nodeId/$nodeId/NN/$ENCLAVE/${mangle(namespace)}/$nodeName"

    fun endpointToken(
        kind: EndpointKind, domainId: Int, sessionId: String, nodeId: Int, entityId: Int,
        namespace: String, nodeName: String, topic: String, type: RosType, qosToken: String,
    ): String = "$LIVELINESS_PREFIX/$domainId/$sessionId/$nodeId/$entityId/${kind.code}/$ENCLAVE/" +
        "${mangle(namespace)}/$nodeName/${mangle(topic)}/${type.ddsName}/${type.hash}/$qosToken"

    /** Publisherの識別子。自分のtokenのキー全体のハッシュになる。 */
    fun gid(publisherToken: String): ByteArray = xxh3Hash128(publisherToken.encodeToByteArray())

    fun attachment(sequence: Long, timeNanos: Long, gid: ByteArray): ByteArray {
        require(gid.size == GID_SIZE)
        return ByteBuffer.allocate(8 + 8 + 1 + GID_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(sequence).putLong(timeNanos).put(GID_SIZE.toByte()).put(gid).array()
    }

    private fun mangle(name: String) = name.replace('/', '%')
}
