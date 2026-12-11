package phoneros2.sensors

import android.Manifest
import android.hardware.camera2.CameraManager
import android.media.Image
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.util.Log
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.CameraIntrinsics
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.UnavailableException
import phoneros2.cdr.CameraInfo
import phoneros2.cdr.CompressedImage
import phoneros2.cdr.Header
import phoneros2.cdr.Image as RosImage
import phoneros2.cdr.Odometry
import phoneros2.cdr.PoseStamped
import phoneros2.cdr.Quaternion
import phoneros2.cdr.RosMessage
import phoneros2.cdr.TFMessage
import phoneros2.cdr.TransformStamped
import phoneros2.cdr.TwistWithCovariance
import phoneros2.cdr.Vector3
import phoneros2.ros.MessagePublisher
import phoneros2.ros.Qos
import java.util.concurrent.atomic.AtomicBoolean

class ArCoreOptions(
    /** 0なら、深度を出さない。 */
    val depthRateHz: Double,
    /** `arcore_odom`→`base_link`のTFも出す。ほかにbase_linkのTFを出すものがあるときは使わない。 */
    val publishTf: Boolean,
    /** base_linkから見た端末の取り付け位置。 */
    val baseToImu: Pose3,
    /** nullなら、カメラ画像を出さない。 */
    val camera: CameraOptions?,
)

/**
 * `arcore/pose`、`arcore/odom`、`arcore/depth`。
 *
 * ARCoreがカメラを占有するので、`camera/`の画像もここから出す（[CameraSource]の代わり。レンズは必ずメインになる）。
 * 座標の原点は始めた場所で、向きは重力に合わせてzが上になる。
 */
class ArCoreSource(
    private val env: SensorEnvironment, private val options: ArCoreOptions, private val tf: StaticTransformPublisher,
) : CameraControl, AutoCloseable {
    init {
        env.requirePermission(Manifest.permission.CAMERA, "ARCore")
    }

    private val pose = env.link.publisher<PoseStamped>("arcore/pose", PoseStamped.TYPE, Qos.SENSOR_DATA, queueSize = 5)
    private val odom = env.link.publisher<Odometry>("arcore/odom", Odometry.TYPE, Qos.SENSOR_DATA, queueSize = 5)
    private val depth = options.depthRateHz.takeIf { it > 0 }?.let { rate ->
        LimitedImage(
            rate, env.link.publisher<RosImage>("arcore/depth", RosImage.TYPE, Qos.SENSOR_DATA, queueSize = 2),
            env.link.publisher("arcore/camera_info", CameraInfo.TYPE, Qos.SENSOR_DATA, queueSize = 2))
    }
    private val image = options.camera?.let { camera ->
        LimitedImage(
            camera.rateHz,
            env.link.publisher<CompressedImage>("camera/image_raw/compressed", CompressedImage.TYPE, Qos.SENSOR_DATA, queueSize = 2),
            env.link.publisher("camera/camera_info", CameraInfo.TYPE, Qos.SENSOR_DATA, queueSize = 2))
    }
    private val dynamicTf = if (options.publishTf) env.link.publisher<TFMessage>("/tf", TFMessage.TYPE, queueSize = 10) else null

    private class LimitedImage<M : RosMessage>(
        rateHz: Double, val publisher: MessagePublisher<M>, val info: MessagePublisher<CameraInfo>,
    ) : AutoCloseable {
        var limiter = RateLimiter(rateHz)
        override fun close() {
            publisher.close()
            info.close()
        }
    }

    private val imuToBase = Transform3(options.baseToImu.position, options.baseToImu.rotation).inverse()
    private val thread = SensorThread("arcore")

    // JPEGの圧縮は重いので、姿勢の計算を待たせないように分ける
    private val jpegThread = SensorThread("arcore-jpeg")
    private val compressing = AtomicBoolean()

    // ここから下は、専用のスレッドだけが触る
    private var gl: OffscreenGl? = null
    private var session: Session? = null
    private var timeBase: CameraTimeBase? = null
    private val velocity = VelocityEstimator()
    private var tracking = false
    private var trackingNotice: String? = "" // 最後に出した知らせ。""は、まだ出していない
    private var mountingKnown = false
    private var lastFrame = 0L
    private var closed = false

    init {
        thread.handler.post(::open)
    }

    private fun open() {
        if (closed) return
        try {
            val context = gl ?: OffscreenGl().also { gl = it }
            val opened = Session(env.context)
            session = opened
            configure(opened)
            opened.setCameraTextureName(context.texture)
            opened.setDisplayGeometry(0, 1, 1)
            opened.resume()
            timeBase = CameraTimeBase(
                env.context.getSystemService(CameraManager::class.java).getCameraCharacteristics(opened.cameraConfig.cameraId))
            env.notice("arcore", null)
            Log.i(TAG, "ARCore: 画像${opened.cameraConfig.imageSize} 深度${opened.config.depthMode}")
            thread.handler.post(::step)
        } catch (e: CameraNotAvailableException) {
            retryLater("カメラを使えない", e)
        } catch (e: UnavailableException) {
            giveUp(e)
        } catch (e: RuntimeException) { // ARCoreの内部の失敗（FatalExceptionなど）
            giveUp(e)
        }
    }

    private fun configure(session: Session) {
        if (options.camera != null) {
            val size = { c: CameraConfig -> c.imageSize.width to c.imageSize.height }
            val configs = session.getSupportedCameraConfigs(
                CameraConfigFilter(session).setFacingDirection(CameraConfig.FacingDirection.BACK))
            val wanted = chooseSize(configs.map(size), options.camera.width, options.camera.height)
            session.cameraConfig = configs.first { size(it) == wanted }
        }
        session.configure(Config(session).apply {
            updateMode = Config.UpdateMode.BLOCKING
            planeFindingMode = Config.PlaneFindingMode.DISABLED
            lightEstimationMode = Config.LightEstimationMode.DISABLED
            focusMode = Config.FocusMode.FIXED
            if (depth != null && session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                depthMode = Config.DepthMode.AUTOMATIC
            } else if (depth != null) {
                env.notice("depth", "ARCore：この端末は深度を出せません")
            }
        })
    }

    private fun step() {
        val session = session ?: return
        val frame = try {
            session.update() // 次の画像が届くまで待つ
        } catch (e: CameraNotAvailableException) {
            return retryLater("カメラを取られた", e)
        } catch (e: RuntimeException) { // ARCoreの内部の失敗。セッションを作り直せば、直ることがある
            return retryLater("途中で止まった", e)
        }
        // 次の画像が間に合わないと、前と同じフレームが返る
        if (frame.androidCameraTimestamp != lastFrame) {
            lastFrame = frame.androidCameraTimestamp
            publish(frame)
        }
        thread.handler.post(::step)
    }

    private fun publish(frame: Frame) {
        val elapsed = timeBase!!.elapsedNanos(frame.androidCameraTimestamp)
        val nowTracking = frame.camera.trackingState == TrackingState.TRACKING
        if (nowTracking != tracking) {
            tracking = nowTracking
            velocity.reset()
            Log.i(TAG, "ARCore: ${if (tracking) "追跡中" else "追跡が途切れた（${frame.camera.trackingFailureReason}）"}")
        }
        val notice = if (nowTracking) null
            else "ARCore：位置を追えていません（${frame.camera.trackingFailureReason.describe()}）。pose、odom、深度は、追えるまで出ません"
        if (notice != trackingNotice) {
            trackingNotice = notice
            env.notice("arcore-tracking", notice)
        }
        if (tracking) {
            publishMounting(frame)
            publishPose(frame, elapsed)
        }
        image?.let { publishImage(it, frame, elapsed) }
        depth?.let { publishDepth(it, frame, elapsed) }
    }

    private fun publishPose(frame: Frame, elapsed: Long) {
        val base = frame.androidSensorPose.toTransform().fromArCoreWorld() * imuToBase
        val header = env.header(elapsed, "arcore_odom")
        val speed = velocity.update(elapsed, base)
        pose.publish(PoseStamped(header, base.toPose()))
        odom.publish(Odometry(
            header, env.frame("base_link"), base.toPose(), diagonal(POSITION_VARIANCE, ROTATION_VARIANCE),
            TwistWithCovariance(
                speed?.linear ?: Vector3.ZERO, speed?.angular ?: Vector3.ZERO,
                if (speed != null) diagonal(VELOCITY_VARIANCE, VELOCITY_VARIANCE) else diagonal(UNKNOWN_VARIANCE, UNKNOWN_VARIANCE))))
        dynamicTf?.publish(TFMessage(listOf(TransformStamped(header, env.frame("base_link"), base.position, base.rotation))))
    }

    /** 端末から見たカメラの位置は変わらないので、分かったときに1回だけ出す。 */
    private fun publishMounting(frame: Frame) {
        if (mountingKnown) return
        mountingKnown = true
        val optical = frame.androidSensorPose.toTransform().inverse() * frame.camera.pose.toTransform() * OPTICAL_IN_OPENGL
        tf.publish(CameraMounting(optical.position, optical.rotation))
    }

    private fun publishImage(output: LimitedImage<CompressedImage>, frame: Frame, elapsed: Long) {
        if (!output.limiter.accept(elapsed) || compressing.get()) return // 前の圧縮が終わっていなければ、この画像は捨てる
        val (info, pixels) = acquire(frame::acquireCameraImage)?.use { picture ->
            val header = env.header(elapsed, "camera_optical_frame")
            undistortedCameraInfo(
                header, picture.width, picture.height, frame.camera.imageIntrinsics.toIntrinsics()) to picture.toNv21()
        } ?: return
        compressing.set(true)
        jpegThread.handler.post {
            output.info.publish(info)
            output.publisher.publish(CompressedImage(info.header, "jpeg", pixels.toJpeg(options.camera!!.jpegQuality)))
            compressing.set(false)
        }
    }

    private fun publishDepth(output: LimitedImage<RosImage>, frame: Frame, elapsed: Long) {
        if (!tracking || !output.limiter.accept(elapsed)) return
        acquire(frame::acquireDepthImage16Bits)?.use { picture ->
            val header = env.header(elapsed, "camera_optical_frame")
            val (width, height) = picture.width to picture.height
            val plane = picture.planes[0]
            val (fullWidth, fullHeight) = frame.camera.textureIntrinsics.imageDimensions
            val intrinsics = frame.camera.textureIntrinsics.toIntrinsics().stretched(fullWidth, fullHeight, width, height)
            output.info.publish(undistortedCameraInfo(header, width, height, intrinsics))
            output.publisher.publish(RosImage(
                header, height, width, "16UC1", step = width * 2, packRows(plane.buffer, plane.rowStride, width * 2, height)))
        }
    }

    /** 始めた直後や、処理が追いつかないときは、画像がないことがある。 */
    private fun acquire(get: () -> Image): Image? = try {
        get()
    } catch (_: NotYetAvailableException) {
        null
    } catch (e: RuntimeException) {
        Log.w(TAG, "ARCore: 画像を取れない: $e")
        null
    }

    /** ARCoreの内部パラメータには、歪みが含まれない。 */
    private fun undistortedCameraInfo(header: Header, width: Int, height: Int, intrinsics: Intrinsics) =
        CameraCalibration(width, height, "plumb_bob", DoubleArray(5), intrinsics).toCameraInfo(header, width, height)

    private fun CameraIntrinsics.toIntrinsics() = Intrinsics(
        focalLength[0].toDouble(), focalLength[1].toDouble(), principalPoint[0].toDouble(), principalPoint[1].toDouble())

    /** 待っても直らない失敗。ほかのセンサは動かし続ける。 */
    private fun giveUp(e: Exception) {
        Log.e(TAG, "ARCore: 使えない", e)
        env.notice("arcore", "ARCore：この端末では使えません（${e.javaClass.simpleName}）")
        closeSession()
    }

    private fun retryLater(reason: String, e: Exception) {
        Log.w(TAG, "ARCore: $reason。${RETRY_MS}ms後に開き直す", e)
        env.notice("arcore", "ARCore：止まりました。開き直しています")
        closeSession()
        if (!closed) thread.handler.postDelayed(::open, RETRY_MS)
    }

    private fun closeSession() {
        session?.close()
        session = null
        tracking = false
        trackingNotice = "" // 開き直したら、追えているかをまた知らせる
        env.notice("arcore-tracking", null)
        velocity.reset()
    }

    override fun setRate(hz: Double) {
        thread.handler.post { image?.limiter = RateLimiter(hz) }
    }

    override fun setTorch(on: Boolean) {
        thread.handler.post {
            val session = session ?: return@post
            try {
                session.configure(session.config.apply { flashMode = if (on) Config.FlashMode.TORCH else Config.FlashMode.OFF })
            } catch (e: RuntimeException) { // ライトのない端末
                Log.w(TAG, "ライトを使えない: $e")
            }
        }
    }

    override fun close() {
        thread.handler.post {
            closed = true
            closeSession()
            gl?.close()
            thread.close()
            jpegThread.close()
        }
        listOfNotNull(pose, odom, depth, image, dynamicTf).forEach { it.close() }
    }

    private companion object {
        const val RETRY_MS = 2000L

        // ARCoreは誤差を教えてくれないので、室内での目安（1cm、0.6度、0.1m/s）を入れておく
        const val POSITION_VARIANCE = 1e-4
        const val ROTATION_VARIANCE = 1e-4
        const val VELOCITY_VARIANCE = 1e-2
        const val UNKNOWN_VARIANCE = 1e6

        /** OpenGLのカメラ座標（右がx、上がy、手前がz）から見た、光学座標（右、下、奥）。 */
        val OPTICAL_IN_OPENGL = Transform3(Vector3.ZERO, Quaternion(1.0, 0.0, 0.0, 0.0))

        fun diagonal(linear: Double, angular: Double) = DoubleArray(36).also {
            for (axis in 0 until 6) it[axis * 7] = if (axis < 3) linear else angular
        }
    }
}

private fun com.google.ar.core.Pose.toTransform() = Transform3(
    Vector3(tx().toDouble(), ty().toDouble(), tz().toDouble()),
    Quaternion(qx().toDouble(), qy().toDouble(), qz().toDouble(), qw().toDouble()))

/** 画面に何も出さないOpenGL。ARCoreは、カメラ画像をテクスチャに書くために、現在のコンテキストを必要とする。 */
private class OffscreenGl : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val context: EGLContext
    private val surface: EGLSurface
    val texture: Int

    init {
        check(EGL14.eglInitialize(display, null, 0, null, 0)) { "EGLを初期化できない" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE)
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) { "EGLの設定がない" }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "EGLを使えない" }
        texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
    }

    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
    }
}

private fun TrackingFailureReason.describe() = when (this) {
    TrackingFailureReason.INSUFFICIENT_LIGHT -> "暗すぎます"
    TrackingFailureReason.EXCESSIVE_MOTION -> "動きが速すぎます"
    TrackingFailureReason.INSUFFICIENT_FEATURES -> "写っているものの模様が足りません"
    TrackingFailureReason.CAMERA_UNAVAILABLE -> "カメラを使えません"
    else -> "端末をゆっくり動かしてください"
}
