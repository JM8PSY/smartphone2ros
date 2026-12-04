package phoneros2.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/**
 * 使うネットワークが替わった（Wi-FiからLTEなど）ときに[onChanged]を呼ぶ。
 *
 * 古いネットワークの接続は、切れたと分かるまで時間がかかるので、待たずにつなぎ直すために使う。
 */
class NetworkWatcher(context: Context, private val onChanged: () -> Unit) :
    ConnectivityManager.NetworkCallback(), AutoCloseable {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var current: Network? = null

    init {
        manager.registerDefaultNetworkCallback(this)
    }

    /** 登録した直後にも、いまのネットワークで1回呼ばれる。 */
    override fun onAvailable(network: Network) {
        val previous = current
        current = network
        if (previous != null && previous != network) onChanged()
    }

    override fun close() = manager.unregisterNetworkCallback(this)
}
