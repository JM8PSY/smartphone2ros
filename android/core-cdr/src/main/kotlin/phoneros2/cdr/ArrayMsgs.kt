package phoneros2.cdr

class MultiArrayDimension(val label: String, val size: Int, val stride: Int)

/** std_msgs/UInt8MultiArray。バイト列を送るだけなら[layout]は空でよい。 */
class UInt8MultiArray(
    val data: ByteArray, val dataOffset: Int = 0, val layout: List<MultiArrayDimension> = emptyList(),
) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = data.size + 64
    override fun write(w: CdrWriter) {
        w.sequence(layout) {
            string(it.label)
            uint32(it.size.toLong())
            uint32(it.stride.toLong())
        }
        w.uint32(dataOffset.toLong())
        w.byteSequence(data)
    }

    companion object {
        val TYPE = RosType("std_msgs/msg/UInt8MultiArray", TypeHashes.STD_MSGS_U_INT8_MULTI_ARRAY)

        fun read(r: CdrReader): UInt8MultiArray {
            val layout = r.sequence { MultiArrayDimension(string(), int32(), int32()) }
            val dataOffset = r.int32()
            return UInt8MultiArray(r.byteSequence(), dataOffset, layout)
        }
    }
}
