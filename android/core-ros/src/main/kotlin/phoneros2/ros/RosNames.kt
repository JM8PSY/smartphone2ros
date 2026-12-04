package phoneros2.ros

/** ROS 2の名前の規則。設定画面の入力チェックにも使う。 */
object RosNames {
    private const val SEGMENT = "[A-Za-z_][A-Za-z0-9_]*"
    private val segment = Regex(SEGMENT)
    private val absolute = Regex("(/$SEGMENT)+")

    /** `/` を含まない1要素（ノード名、端末名）。 */
    fun isValidSegment(name: String) = segment.matches(name) && "__" !in name

    /** `/` で始まるトピック名。 */
    fun isValidTopic(name: String) = absolute.matches(name) && "__" !in name

    fun isValidNamespace(name: String) = name == "/" || isValidTopic(name)

    /** `/` で始まらないトピック名を、名前空間の下に置く。 */
    fun resolve(namespace: String, topic: String): String = when {
        topic.startsWith("/") -> topic
        namespace == "/" -> "/$topic"
        else -> "$namespace/$topic"
    }
}
