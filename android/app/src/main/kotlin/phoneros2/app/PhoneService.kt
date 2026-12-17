package phoneros2.app

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import phoneros2.ros.LinkState
import phoneros2.ros.TopicStats
import kotlin.concurrent.thread

/** 画面を閉じても送信を続けるためのForegroundService。 */
class PhoneService : Service() {
    private lateinit var notifications: NotificationManager
    private var stopping = false
    private var restartAfterStop = false
    private var grantedAtStart = emptySet<String>()
    /** 画面に出ていないときに始めた（端末の起動時、アプリの更新後、落ちた後の自動の再開）。 */
    private var startedInBackground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "送信中の表示", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutDown()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_REFRESH) {
            if (runtime != null) {
                enterForeground()
                restartIfUsableThingsChanged()
            } else if (!stopping) {
                stopSelf()
            }
            return START_STICKY
        }
        if (!enterForeground()) {
            notifications.notify(STOPPED_NOTIFICATION_ID, stoppedNotification())
            stopSelf()
            return START_NOT_STICKY
        }
        notifications.cancel(STOPPED_NOTIFICATION_ID)
        // intentがnullなのは、落ちた後にAndroidが再開したとき
        startedInBackground = intent == null || intent.getBooleanExtra(EXTRA_IN_BACKGROUND, false)
        if (stopping) restartAfterStop = true else startRuntime()
        return START_STICKY
    }

    /**
     * アプリが落ちて自動で再起動したときや、端末の起動時に始めたときは、画面に出ていないので、カメラと位置情報の
     * 使用を断られる。Android 15は、端末の起動時にcameraの種類で始めること自体を禁じている
     * （[BootReceiver]）。使える種類まで落として始め、始められなければfalseを返す
     * （電池の最適化の対象で、自動では始められないときなど）。
     */
    private fun enterForeground(): Boolean {
        for (types in candidateTypes()) {
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(mutableStatus.value.link), types)
                return true
            } catch (e: SecurityException) {
                Log.w(TAG, "この種類では始められない（$types）: ${e.message}")
            } catch (e: ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "この種類では始められない（$types）: ${e.message}")
            }
        }
        return false
    }

    /** 使いたい種類と、断られたときに落としていく順。カメラは、端末の起動時には使えない。 */
    private fun candidateTypes(): List<Int> {
        val wanted = serviceTypes()
        return listOf(
            wanted,
            wanted and ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA.inv(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        ).distinct()
    }

    private fun startRuntime() {
        if (runtime != null) return
        val settings = SettingsStore.get(this).settings.value
        // 画面の開始ボタンは確かめてから押せるが、落ちた後の自動の再開は、保存された設定をそのまま使う
        val problems = settings.problems()
        if (problems.isNotEmpty()) {
            Log.e(TAG, "設定が正しくないので始めない: ${problems.joinToString(" / ")}")
            mutableStatus.value = ServiceStatus() // 理由は、画面が設定から出す
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            notifications.notify(STOPPED_NOTIFICATION_ID, stoppedNotification("設定を直して、開始を押してください：${problems.first()}"))
            stopSelf()
            return
        }
        generation++
        grantedAtStart = grantedPermissions()
        mutableStatus.value = ServiceStatus(running = true)
        runtime = PhoneRuntime(this, settings, listener)
    }

    /** センサが使う実行時の権限のうち、今許可されているもの。 */
    private fun grantedPermissions(): Set<String> = SENSOR_PERMISSIONS.filter(::isGranted).toSet()

    /**
     * アプリが開かれた（画面に出た）ときに、センサを開き直す必要があれば開き直す。
     *
     * - 画面に出ていないときに始めた分：Androidが、カメラと位置情報を使わせない。位置情報は、登録まではできても
     *   止められたままになるので、断られたかどうかでは分からない。開かれたら、必ず開き直す
     * - 権限が変わったとき：権限の要るセンサは、始めたときに断られると、そのままになる
     */
    private fun restartIfUsableThingsChanged() {
        if (runtime == null || stopping) return
        if (!startedInBackground && grantedPermissions() == grantedAtStart) return
        Log.i(TAG, "アプリが開かれたか、権限が変わったので、センサを開き直す")
        startedInBackground = false
        shutDown()
        restartAfterStop = true
    }

    /** 権限のない種類を渡すと例外になるので、許可されたものだけにする。 */
    private fun serviceTypes(): Int {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        if (isGranted(Manifest.permission.ACCESS_FINE_LOCATION)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        if (isGranted(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        return types
    }

    private fun isGranted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private val listener = object : RuntimeListener {
        override fun onLink(state: LinkState) {
            mutableStatus.update { it.copy(link = state) }
            if (state != LinkState.Stopped) notifications.notify(NOTIFICATION_ID, notification(state))
        }

        override fun onProblems(problems: List<String>) = mutableStatus.update { it.copy(problems = problems) }
        override fun onDisplay(text: String) = mutableStatus.update { it.copy(displayText = text) }
    }

    /** 接続を試している途中だと数秒かかるので、別のスレッドで閉じる。その間に開始を頼まれたら、閉じてから始める。 */
    private fun shutDown() {
        restartAfterStop = false
        if (stopping) return
        stopping = true
        val closing = runtime
        runtime = null
        thread(name = "shutdown") {
            closing?.close()
            mainExecutor.execute {
                stopping = false
                if (restartAfterStop) {
                    startRuntime()
                } else {
                    mutableStatus.value = ServiceStatus()
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    override fun onDestroy() {
        if (runtime != null) shutDown() // 設定アプリなど、外から止められたとき
    }

    private fun notification(state: LinkState): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PhoneService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(state.describe())
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "停止", stop)
            .build()
    }

    private fun stoppedNotification(reason: String = "アプリを開いて、開始を押してください"): Notification =
        NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("送信が止まりました")
        .setContentText(reason)
        .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
        .setContentIntent(
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setAutoCancel(true)
        .build()

    companion object {
        private const val CHANNEL = "running"
        private const val NOTIFICATION_ID = 1
        private const val STOPPED_NOTIFICATION_ID = 2
        private const val ACTION_STOP = "phoneros2.app.STOP"
        private const val ACTION_REFRESH = "phoneros2.app.REFRESH"
        private const val EXTRA_IN_BACKGROUND = "phoneros2.app.IN_BACKGROUND"
        private val SENSOR_PERMISSIONS = listOf(
            Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.BLUETOOTH_SCAN)

        private val mutableStatus = MutableStateFlow(ServiceStatus())
        val status: StateFlow<ServiceStatus> = mutableStatus.asStateFlow()

        @Volatile
        private var runtime: PhoneRuntime? = null
        @Volatile private var generation = 0

        /** トピックごとの送信数。画面が見えている間だけ、画面から読みに来る。 */
        fun topicStats(): List<TopicStats> = runtime?.topicStats().orEmpty()

        /** 動いているものの区別。始め直すと変わる（数え直すので、レートを数え始めからやり直す）。 */
        fun runtimeKey(): Int = generation

        /** [inBackground]は、画面に出ていないとき（端末の起動時やアプリの更新後）に始めるとき。 */
        fun start(context: Context, inBackground: Boolean = false) = ContextCompat.startForegroundService(
            context, Intent(context, PhoneService::class.java).putExtra(EXTRA_IN_BACKGROUND, inBackground))

        /** 動いていれば、今の権限と画面の状態で使えるものを取り直す。止まっていれば、何もしない。 */
        fun refresh(context: Context) {
            if (runtime != null) context.startService(Intent(context, PhoneService::class.java).setAction(ACTION_REFRESH))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, PhoneService::class.java).setAction(ACTION_STOP))
        }
    }
}

/** 画面に出すサービスの様子。 */
data class ServiceStatus(
    val running: Boolean = false,
    val link: LinkState = LinkState.Stopped,
    /** 動かせなかったセンサと、その理由。 */
    val problems: List<String> = emptyList(),
    /** PCから`cmd/display`で送られた文字。 */
    val displayText: String = "",
)

fun LinkState.describe(): String = when (this) {
    LinkState.Stopped -> "停止中"
    LinkState.Connecting -> "ルータに接続しています"
    LinkState.Connected -> "ルータに接続済み"
    LinkState.Lost -> "ルータとの接続が切れました。つなぎ直しています"
    is LinkState.Retrying -> "ルータにつながりません。もう一度試します"
}
