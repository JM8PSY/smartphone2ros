package phoneros2.sensors

/** 同じ相手から何度も届くものを、最後の1つだけ残してためる。 */
class LatestTable<K, V> {
    private val values = LinkedHashMap<K, V>()

    @Synchronized
    fun put(key: K, value: V) {
        values[key] = value
    }

    /** たまった分を返して、空にする。 */
    @Synchronized
    fun drain(): Map<K, V> = LinkedHashMap(values).also { values.clear() }
}
