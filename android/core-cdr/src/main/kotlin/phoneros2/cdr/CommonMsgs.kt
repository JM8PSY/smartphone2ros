package phoneros2.cdr

// 複数の型から使われる、builtin_interfaces・std_msgs・geometry_msgsの部品。

class Time(val sec: Int, val nanosec: Long) {
    fun write(w: CdrWriter) {
        w.int32(sec)
        w.uint32(nanosec)
    }

    companion object {
        private const val NANOS_PER_SEC = 1_000_000_000L

        /** UNIXエポックからのナノ秒。 */
        fun ofNanos(nanos: Long) =
            Time(Math.floorDiv(nanos, NANOS_PER_SEC).toInt(), Math.floorMod(nanos, NANOS_PER_SEC))
    }
}

class Header(val stamp: Time, val frameId: String) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        stamp.write(w)
        w.string(frameId)
    }

    companion object {
        val TYPE = RosType("std_msgs/msg/Header", TypeHashes.STD_MSGS_HEADER)
    }
}

/** std_msgs/String。kotlin.Stringと紛れないように名前を変えてある。 */
class StringMsg(val data: String) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) = w.string(data)

    companion object {
        val TYPE = RosType("std_msgs/msg/String", TypeHashes.STD_MSGS_STRING)
        fun read(r: CdrReader) = StringMsg(r.string())
    }
}

/** std_msgs/Bool。 */
class BoolMsg(val data: Boolean) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) = w.bool(data)

    companion object {
        val TYPE = RosType("std_msgs/msg/Bool", TypeHashes.STD_MSGS_BOOL)
        fun read(r: CdrReader) = BoolMsg(r.bool())
    }
}

/** std_msgs/Int32。 */
class Int32Msg(val data: Int) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) = w.int32(data)

    companion object {
        val TYPE = RosType("std_msgs/msg/Int32", TypeHashes.STD_MSGS_INT32)
        fun read(r: CdrReader) = Int32Msg(r.int32())
    }
}

class Vector3(val x: Double, val y: Double, val z: Double) {
    fun write(w: CdrWriter) {
        w.float64(x)
        w.float64(y)
        w.float64(z)
    }

    companion object {
        val ZERO = Vector3(0.0, 0.0, 0.0)
    }
}

class Quaternion(val x: Double, val y: Double, val z: Double, val w: Double) {
    fun write(w: CdrWriter) {
        w.float64(x)
        w.float64(y)
        w.float64(z)
        w.float64(this.w)
    }

    companion object {
        val IDENTITY = Quaternion(0.0, 0.0, 0.0, 1.0)
    }
}
