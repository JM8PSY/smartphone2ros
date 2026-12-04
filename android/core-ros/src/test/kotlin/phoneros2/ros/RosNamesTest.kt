package phoneros2.ros

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RosNamesTest {
    @Test
    fun `relative topics go under the namespace and absolute ones do not`() {
        assertEquals("/phone/pixel7a/imu/data", RosNames.resolve("/phone/pixel7a", "imu/data"))
        assertEquals("/imu/data", RosNames.resolve("/", "imu/data"))
        assertEquals("/tf_static", RosNames.resolve("/phone/pixel7a", "/tf_static"))
    }

    @Test
    fun `accepts valid namespaces`() {
        listOf("/", "/phone", "/phone/pixel7a", "/_a/b_1").forEach { assertTrue(RosNames.isValidNamespace(it), it) }
    }

    @Test
    fun `rejects namespaces that ROS 2 would refuse`() {
        // %や*はZenohのキーの意味を変えてしまう
        listOf("", "phone", "/phone/", "//phone", "/phone/7a", "/a b", "/a-b", "/a%b", "/a*", "/日本", "/a__b")
            .forEach { assertFalse(RosNames.isValidNamespace(it), it) }
    }

    @Test
    fun `a name segment is a single valid token`() {
        assertTrue(RosNames.isValidSegment("pixel7a"))
        listOf("", "7a", "a/b", "a-b").forEach { assertFalse(RosNames.isValidSegment(it), it) }
    }
}
