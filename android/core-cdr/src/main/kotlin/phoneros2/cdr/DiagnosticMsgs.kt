package phoneros2.cdr

class DiagnosticStatus(
    val level: Level,
    val name: String,
    val message: String,
    val hardwareId: String,
    val values: List<Pair<String, String>> = emptyList(),
) {
    /** 並びは、msgの定数の値（0〜3）と同じ。 */
    enum class Level { OK, WARN, ERROR, STALE }

    fun write(w: CdrWriter) {
        w.uint8(level.ordinal)
        w.string(name)
        w.string(message)
        w.string(hardwareId)
        w.sequence(values) { (key, value) ->
            string(key)
            string(value)
        }
    }
}

class DiagnosticArray(val header: Header, val status: List<DiagnosticStatus>) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = 4096
    override fun write(w: CdrWriter) {
        header.write(w)
        w.sequence(status) { it.write(this) }
    }

    companion object {
        val TYPE = RosType("diagnostic_msgs/msg/DiagnosticArray", TypeHashes.DIAGNOSTIC_MSGS_DIAGNOSTIC_ARRAY)
    }
}
