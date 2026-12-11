package phoneros2.sensors

import android.Manifest
import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import phoneros2.cdr.CameraInfo
import phoneros2.cdr.CompressedImage
import phoneros2.cdr.Header
import phoneros2.cdr.Vector3
import phoneros2.ros.Qos

enum class JpegEncoder {
    /** ハードウェアで間に合えばそれを、間に合わなければソフトウェアを使う。 */
    AUTO, HARDWARE, SOFTWARE
}

class CameraOptions(
    val lens: LensChoice,
    val width: Int,
    val height: Int,
    val rateHz: Double,
    val jpegQuality: Int,
    val encoder: JpegEncoder,
    /** PCで校正した値。端末に書き込まれた値より優先する。 */
    val calibration: CameraCalibration?,
)

/**
 * `camera/image_raw/compressed`と`camera/camera_info`。
 *
 * 画像は受光面の向きのまま送る（端末を縦に持つと横倒しになる）。向きは`/tf_static`が表す。
 */
class CameraSource(private val env: SensorEnvironment, private val options: CameraOptions) : CameraControl, AutoCloseable {
    init {
        env.requirePermission(Manifest.permission.CAMERA, "カメラ")
    }

    private val manager = env.context.getSystemService(CameraManager::class.java)
    private val lens = chooseLens(listLenses(manager), options.lens) ?: throw SensorUnavailable("カメラ：使えるレンズがありません")
    private val traits = manager.getCameraCharacteristics(lens.physicalId ?: lens.id)
    private val timeBase = CameraTimeBase(traits)
    private val useHardwareJpeg: Boolean
    private val size: Size
    private val cameraInfo: (Header) -> CameraInfo

    val mounting = CameraMounting(
        lensPosition(),
        opticalFrameFromLensPose(traits.lensPoseRotation())
            ?: opticalFrameInDevice(lens.facing, traits[CameraCharacteristics.SENSOR_ORIENTATION] ?: 90))

    init {
        val jpeg = bestSize(ImageFormat.JPEG)
        useHardwareJpeg = when (options.encoder) {
            JpegEncoder.HARDWARE -> true
            JpegEncoder.SOFTWARE -> false
            JpegEncoder.AUTO -> bestSize(ImageFormat.YUV_420_888).let { yuv ->
                preferHardwareJpeg(jpeg.width to jpeg.height, yuv.width to yuv.height, options.width, options.height,
                    jpegFrameNanos(jpeg), options.rateHz)
            }
        }
        size = if (useHardwareJpeg) jpeg else bestSize(ImageFormat.YUV_420_888)
        cameraInfo = cameraInfoFactory()
        Log.i(TAG, "カメラ: ${lens.id}/${lens.physicalId} 画角${lens.horizontalFov.toInt()}度 $size " +
            "JPEG=${if (useHardwareJpeg) "ハードウェア" else "ソフトウェア"}（1枚${jpegFrameNanos(jpeg) / 1_000_000}ms） " +
            "時刻の基準=${traits[CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE]} 位置の基準=${traits[CameraCharacteristics.LENS_POSE_REFERENCE]}")
    }

    private val images = env.link.publisher<CompressedImage>(
        "camera/image_raw/compressed", CompressedImage.TYPE, Qos.SENSOR_DATA, queueSize = 2)
    private val infos = env.link.publisher<CameraInfo>("camera/camera_info", CameraInfo.TYPE, Qos.SENSOR_DATA, queueSize = 2)
    private val thread = SensorThread("camera")
    private val reader = ImageReader.newInstance(
        size.width, size.height, if (useHardwareJpeg) ImageFormat.JPEG else ImageFormat.YUV_420_888, MAX_IMAGES)

    // ここから下は、カメラのスレッドだけが触る
    private var limiter = RateLimiter(options.rateHz)
    private var rateHz = options.rateHz
    private var torch = false
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var closed = false
    private val reopen = Runnable(::open)

    init {
        reader.setOnImageAvailableListener({ onImage(it) }, thread.handler)
        thread.handler.post(::open)
    }

    override fun setRate(hz: Double) {
        thread.handler.post {
            rateHz = hz
            limiter = RateLimiter(hz)
            startCapture()
        }
    }

    override fun setTorch(on: Boolean) {
        thread.handler.post {
            torch = on
            startCapture()
        }
    }

    @SuppressLint("MissingPermission") // 最初に確かめている
    private fun open() {
        if (closed || device != null) return
        try {
            manager.openCamera(lens.id, thread.handler::post, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) return camera.close()
                    device = camera
                    env.notice("camera", null)
                    createSession(camera)
                }

                override fun onDisconnected(camera: CameraDevice) = reopenLater(camera, "ほかのアプリに取られた")
                override fun onError(camera: CameraDevice, error: Int) = reopenLater(camera, "エラー$error")
            })
        } catch (e: CameraAccessException) {
            reopenLater(null, e.message)
        }
    }

    private fun createSession(camera: CameraDevice) {
        val output = OutputConfiguration(reader.surface)
        lens.physicalId?.let(output::setPhysicalCameraId)
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(configured: CameraCaptureSession) {
                session = configured
                startCapture()
            }

            override fun onConfigureFailed(failed: CameraCaptureSession) = reopenLater(camera, "設定できない", UNSUPPORTED)
        }
        try {
            camera.createCaptureSession(
                SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(output), thread.handler::post, callback))
        } catch (e: CameraAccessException) {
            reopenLater(camera, e.message)
        } catch (e: IllegalArgumentException) {
            reopenLater(camera, e.message, UNSUPPORTED)
        } catch (_: IllegalStateException) {
            // 開いた直後に閉じられた。onDisconnectedかonErrorが後始末をする
        }
    }

    private fun startCapture() {
        val session = session ?: return
        try {
            session.setRepeatingRequest(captureRequest(session.device), null, thread.handler)
        } catch (e: CameraAccessException) {
            reopenLater(session.device, e.message)
        } catch (_: IllegalStateException) {
            // カメラかセッションが閉じた直後。onDisconnectedかonErrorが後始末をする
        }
    }

    private fun captureRequest(camera: CameraDevice): CaptureRequest {
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        request.addTarget(reader.surface)
        request[CaptureRequest.JPEG_QUALITY] = options.jpegQuality.toByte()
        traits[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES]?.let { ranges ->
            val (low, high) = chooseFpsRange(ranges.map { it.lower to it.upper }, rateHz)
            request[CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE] = Range(low, high)
        }
        if (torch) request[CaptureRequest.FLASH_MODE] = CameraMetadata.FLASH_MODE_TORCH
        // 画像を動かしたりゆがめたりする補正は、校正値と合わなくなるので切る
        request[CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE] = CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF
        request.turnOffIfSupported(
            CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
        request.turnOffIfSupported(
            CameraCharacteristics.DISTORTION_CORRECTION_AVAILABLE_MODES,
            CaptureRequest.DISTORTION_CORRECTION_MODE, CameraMetadata.DISTORTION_CORRECTION_MODE_OFF)
        return request.build()
    }

    private fun CaptureRequest.Builder.turnOffIfSupported(
        modes: CameraCharacteristics.Key<IntArray>, key: CaptureRequest.Key<Int>, off: Int,
    ) {
        if (traits[modes]?.contains(off) == true) this[key] = off
    }

    /**
     * 開くのに失敗すると、onErrorが呼ばれたうえに例外も出る。1回の失敗で2回呼ばれても、予約は1つだけにする
     * （そうしないと、再試行のたびに予約が倍に増える）。
     */
    private fun reopenLater(camera: CameraDevice?, reason: String?, notice: String = IN_USE) {
        camera?.close()
        if (closed || (camera != null && device != null && camera !== device)) return // 前の接続の後始末
        closeDevice()
        if (thread.handler.hasCallbacks(reopen)) return
        Log.w(TAG, "カメラ: $reason。${RETRY_MS}ms後に開き直す")
        env.notice("camera", notice)
        thread.handler.postDelayed(reopen, RETRY_MS)
    }

    private fun closeDevice() {
        session = null
        device?.close()
        device = null
    }

    private fun onImage(source: ImageReader) {
        val image = source.acquireLatestImage() ?: return
        image.use {
            if (closed || !limiter.accept(image.timestamp)) return
            val header = env.header(timeBase.elapsedNanos(image.timestamp), "camera_optical_frame")
            infos.publish(cameraInfo(header))
            images.publish(CompressedImage(header, "jpeg", if (useHardwareJpeg) image.jpegBytes() else image.toNv21().toJpeg(options.jpegQuality)))
        }
    }

    private fun bestSize(format: Int): Size {
        val map = traits[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
        val sizes = map?.getOutputSizes(format)?.map { it.width to it.height }.orEmpty()
        if (sizes.isEmpty()) throw SensorUnavailable("カメラ：このレンズは画像を出せません")
        val (width, height) = chooseSize(sizes, options.width, options.height)
        return Size(width, height)
    }

    /** ハードウェアでJPEGを1枚作るのにかかる時間。 */
    private fun jpegFrameNanos(size: Size): Long {
        val map = traits[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]!!
        return map.getOutputMinFrameDuration(ImageFormat.JPEG, size) + map.getOutputStallDuration(ImageFormat.JPEG, size)
    }

    private fun cameraInfoFactory(): (Header) -> CameraInfo {
        val array = traits[CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE]
            ?: traits[CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE]!!
        val calibration = options.calibration ?: deviceCalibration(
            traits[CameraCharacteristics.LENS_INTRINSIC_CALIBRATION], traits[CameraCharacteristics.LENS_DISTORTION],
            array.width(), array.height(), size.width, size.height)
        if (calibration == null) {
            env.notice("calibration", "カメラ：端末に校正値がないので、camera_infoのKは0です")
            return { uncalibratedCameraInfo(it, size.width, size.height) }
        }
        val toInfo = { header: Header -> calibration.toCameraInfo(header, size.width, size.height) }
        toInfo(env.header(SystemClock.elapsedRealtimeNanos(), "")) // 縦横比が合わなければ、ここで分かる
        return toInfo
    }

    /** 端末座標から見たレンズの位置。分からなければ原点。 */
    private fun lensPosition(): Vector3 {
        val relativeToGyro = traits[CameraCharacteristics.LENS_POSE_REFERENCE] == CameraMetadata.LENS_POSE_REFERENCE_GYROSCOPE
        val t = traits[CameraCharacteristics.LENS_POSE_TRANSLATION]?.takeIf { relativeToGyro } ?: return Vector3.ZERO
        return Vector3(t[0].toDouble(), t[1].toDouble(), t[2].toDouble())
    }

    private fun CameraCharacteristics.lensPoseRotation(): FloatArray? =
        this[CameraCharacteristics.LENS_POSE_ROTATION]
            .takeIf { this[CameraCharacteristics.LENS_POSE_REFERENCE] != CameraMetadata.LENS_POSE_REFERENCE_UNDEFINED }

    override fun close() {
        thread.handler.post {
            closed = true
            closeDevice()
            reader.close()
            thread.close()
        }
        images.close()
        infos.close()
    }

    private companion object {
        const val MAX_IMAGES = 3
        const val RETRY_MS = 2000L
        const val IN_USE = "カメラ：使えません。空くのを待っています"
        const val UNSUPPORTED = "カメラ：このレンズと解像度では始められません。設定で、レンズか解像度を変えてください"
    }
}

private fun Image.jpegBytes(): ByteArray = planes[0].buffer.let { buffer -> ByteArray(buffer.remaining()).also(buffer::get) }

private fun listLenses(manager: CameraManager): List<LensInfo> = manager.cameraIdList.flatMap { id ->
    val logical = manager.getCameraCharacteristics(id)
    (listOf<String?>(null) + logical.physicalCameraIds).mapNotNull { physicalId ->
        val traits = physicalId?.let(manager::getCameraCharacteristics) ?: logical
        val facing = when (traits[CameraCharacteristics.LENS_FACING]) {
            CameraMetadata.LENS_FACING_BACK -> LensFacing.BACK
            CameraMetadata.LENS_FACING_FRONT -> LensFacing.FRONT
            else -> return@mapNotNull null
        }
        val focalLength = traits[CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS]?.firstOrNull() ?: return@mapNotNull null
        val sensor = traits[CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE] ?: return@mapNotNull null
        LensInfo(id, physicalId, facing, focalLength, sensor.width)
    }
}
