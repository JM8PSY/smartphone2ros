package phoneros2.cdr

/** geometry_msgs/TransformStamped。 */
class TransformStamped(
    val header: Header,
    val childFrameId: String,
    val translation: Vector3,
    val rotation: Quaternion,
) {
    fun write(w: CdrWriter) {
        header.write(w)
        w.string(childFrameId)
        translation.write(w)
        rotation.write(w)
    }
}

class TFMessage(val transforms: List<TransformStamped>) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) = w.sequence(transforms) { it.write(this) }

    companion object {
        val TYPE = RosType("tf2_msgs/msg/TFMessage", TypeHashes.TF2_MSGS_TF_MESSAGE)
    }
}
