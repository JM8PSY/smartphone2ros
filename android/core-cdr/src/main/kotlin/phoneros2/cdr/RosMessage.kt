package phoneros2.cdr

/** ROS 2の型。[name]は `sensor_msgs/msg/Imu` の形。 */
data class RosType(val name: String, val hash: String) {
    /** 通信で使う型名。`sensor_msgs::msg::dds_::Imu_` の形。 */
    val ddsName: String = name.split("/").let { (pkg, kind, type) -> "$pkg::$kind::dds_::${type}_" }
}

/** トピックに流せるメッセージ。入れ子でしか使わない型は実装しない。 */
interface RosMessage {
    val type: RosType

    /** 書き込み先の初期容量。大きな配列を持つ型だけ上書きする。 */
    val sizeHint: Int get() = 512

    fun write(w: CdrWriter)

    fun toPayload(): ByteArray = CdrWriter(sizeHint).also(::write).toByteArray()
}
