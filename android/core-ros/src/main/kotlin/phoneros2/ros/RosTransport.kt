package phoneros2.ros

/** RosNodeが使うZenohの操作。 */
interface RosTransport : AutoCloseable {
    /** ZenohのセッションID（ZID）の文字列表現。 */
    val sessionId: String

    /** liveliness tokenを宣言する。戻り値を閉じると取り消す。 */
    fun declareToken(key: String): AutoCloseable

    fun declarePublisher(key: String, qos: Qos): TransportPublisher
}

interface TransportPublisher : AutoCloseable {
    fun put(payload: ByteArray, attachment: ByteArray)
}
