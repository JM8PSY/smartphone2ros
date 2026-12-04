package phoneros2.cdr

// geometry_msgsとnav_msgs。6x6の共分散は、並進xyz、回転xyzの順の行優先。

class Pose(val position: Vector3, val orientation: Quaternion) {
    fun write(w: CdrWriter) {
        position.write(w)
        orientation.write(w)
    }
}

class TwistWithCovariance(val linear: Vector3, val angular: Vector3, val covariance: DoubleArray) {
    fun write(w: CdrWriter) {
        linear.write(w)
        angular.write(w)
        w.float64Array(covariance, 36)
    }
}

class TwistWithCovarianceStamped(val header: Header, val twist: TwistWithCovariance) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        twist.write(w)
    }

    companion object {
        val TYPE = RosType(
            "geometry_msgs/msg/TwistWithCovarianceStamped", TypeHashes.GEOMETRY_MSGS_TWIST_WITH_COVARIANCE_STAMPED)
    }
}

class PoseStamped(val header: Header, val pose: Pose) : RosMessage {
    override val type get() = TYPE
    override fun write(w: CdrWriter) {
        header.write(w)
        pose.write(w)
    }

    companion object {
        val TYPE = RosType("geometry_msgs/msg/PoseStamped", TypeHashes.GEOMETRY_MSGS_POSE_STAMPED)
    }
}

/** 姿勢は`header.frameId`から見た値、速度は[childFrameId]から見た値。 */
class Odometry(
    val header: Header,
    val childFrameId: String,
    val pose: Pose,
    val poseCovariance: DoubleArray,
    val twist: TwistWithCovariance,
) : RosMessage {
    override val type get() = TYPE
    override val sizeHint get() = 768
    override fun write(w: CdrWriter) {
        header.write(w)
        w.string(childFrameId)
        pose.write(w)
        w.float64Array(poseCovariance, 36)
        twist.write(w)
    }

    companion object {
        val TYPE = RosType("nav_msgs/msg/Odometry", TypeHashes.NAV_MSGS_ODOMETRY)
    }
}
