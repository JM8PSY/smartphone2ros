package phoneros2.sensors

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.util.Log
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import phoneros2.cdr.UInt8MultiArray

/** USB-OTGでつないだマイコンとの中継。`serial/tx`で受けたバイト列を送り、届いたものを`serial/rx`に出す。 */
class SerialSource(private val env: SensorEnvironment, private val baudRate: Int) : AutoCloseable {
    private val context: Context = env.context
    private val manager = context.getSystemService(UsbManager::class.java)
    private var askedDevice: String? = null // 読む側のスレッドだけが触る

    private val received = env.link.publisher<UInt8MultiArray>("serial/rx", UInt8MultiArray.TYPE, queueSize = 100)
    private val bridge = SerialBridge(::open, onReceived = { received.publish(UInt8MultiArray(it)) })
    private val subscription = env.link.subscribe("serial/tx", UInt8MultiArray.TYPE, UInt8MultiArray::read) { message ->
        if (!bridge.send(message.data)) Log.w(TAG, "シリアル: ${message.data.size}バイトを捨てた")
    }

    private fun open(): SerialConnection? {
        val driver = UsbSerialProber.getDefaultProber().findAllDrivers(manager).firstOrNull()
        if (driver == null) {
            env.notice("serial", null)
            askedDevice = null // 抜かれたら、次に挿されたときにまた許可を求める
            return null
        }
        val device = driver.device
        if (!manager.hasPermission(device)) {
            if (askedDevice != device.deviceName) {
                askedDevice = device.deviceName
                // 返事は受け取らない。許可されたかどうかは、次に開くときに分かる
                val intent = Intent("phoneros2.USB_PERMISSION").setPackage(context.packageName)
                manager.requestPermission(device, PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE))
                env.notice("serial", "USBシリアル：端末の画面で、USB機器へのアクセスを許可してください")
            }
            return null
        }
        val usb = manager.openDevice(device) ?: return null
        val port = driver.ports[0]
        try {
            port.open(usb)
            port.setParameters(baudRate, UsbSerialPort.DATABITS_8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            // Arduinoには、DTRが立つまで送ってこないものがある。対応していない変換チップでは、何もしない
            runCatching { port.dtr = true }
        } catch (e: Exception) {
            usb.close()
            env.notice("serial", "USBシリアル：${baudRate}bpsで開けません（${e.message ?: e.javaClass.simpleName}）")
            throw e
        }
        env.notice("serial", null)
        Log.i(TAG, "シリアル: ${device.productName} を${baudRate}bpsで開いた")
        return UsbConnection(port)
    }

    private class UsbConnection(private val port: UsbSerialPort) : SerialConnection {
        private val buffer = ByteArray(4096)

        override fun read(): ByteArray = buffer.copyOf(port.read(buffer, READ_TIMEOUT_MS))
        override fun write(data: ByteArray) = port.write(data, WRITE_TIMEOUT_MS)
        override fun close() {
            runCatching { port.close() } // 抜かれた後は例外になる
        }
    }

    override fun close() {
        subscription.close()
        bridge.close()
        received.close()
    }

    private companion object {
        const val READ_TIMEOUT_MS = 100
        const val WRITE_TIMEOUT_MS = 1000
    }
}
