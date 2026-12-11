package phoneros2.ros

/** RosNodeが使うZenohの操作。 */
interface RosTransport : AutoCloseable {
    /** ZenohのセッションID（ZID）の文字列表現。 */
    val sessionId: String

    /** ルータとつながっているか。切れてもZenohが自分でつなぎ直すので、falseからtrueに戻ることがある。 */
    val isConnected: Boolean

    /** liveliness tokenを宣言する。戻り値を閉じると取り消す。 */
    fun declareToken(key: String): AutoCloseable

    fun declarePublisher(key: String, qos: Qos): TransportPublisher

    /** [onPayload]は、通信路のスレッドから呼ばれる。 */
    fun declareSubscriber(key: String, onPayload: (ByteArray) -> Unit): AutoCloseable

    /**
     * ルータの時計を測る往復を用意する（[RouterClockSync]が使う）。[onRouterTime]は、送った印と、ルータがそれに付けた時刻
     * （UNIXエポックからのナノ秒）を受け取る。通信路のスレッドから呼ばれる。できない通信路ならnull。
     */
    fun openClockProbe(onRouterTime: (id: Long, routerNanos: Long) -> Unit): ClockProbe? = null
}

interface TransportPublisher : AutoCloseable {
    fun put(payload: ByteArray, attachment: ByteArray)
}
