package com.example.miirremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * Manages Bluetooth HID Device registration and reports (Keyboard, Consumer Control, Mouse)
 * on Android 9.0+ (API 28+) so the phone can control Mi TV / Android TV wirelessly
 * without any companion app on the TV.
 */
class BluetoothHidController(
    private val context: Context,
    private val listener: Listener
) {

    enum class ConnectionState {
        UNAVAILABLE,
        PERMISSION_REQUIRED,
        DISCONNECTED,
        REGISTERED,
        CONNECTING,
        CONNECTED
    }

    interface Listener {
        fun onStateChanged(state: ConnectionState, deviceName: String? = null)
        fun onError(message: String)
    }

    companion object {
        private const val REPORT_ID_KEYBOARD: Int = 1
        private const val REPORT_ID_CONSUMER: Int = 2
        private const val REPORT_ID_MOUSE: Int = 3

        // USB HID Keyboard Modifiers & Usage IDs (Page 0x07)
        const val MOD_NONE: Byte = 0x00
        const val MOD_LEFT_SHIFT: Byte = 0x02

        const val KEY_ENTER: Byte = 0x28
        const val KEY_ESCAPE: Byte = 0x29
        const val KEY_BACKSPACE: Byte = 0x2A
        const val KEY_TAB: Byte = 0x2B
        const val KEY_SPACE: Byte = 0x2C
        const val KEY_PAGE_UP: Byte = 0x4B
        const val KEY_PAGE_DOWN: Byte = 0x4E
        const val KEY_RIGHT: Byte = 0x4F
        const val KEY_LEFT: Byte = 0x50
        const val KEY_DOWN: Byte = 0x51
        const val KEY_UP: Byte = 0x52
        const val KEY_MENU: Byte = 0x76

        // USB HID Consumer Control Usage IDs (Page 0x0C)
        const val CONSUMER_POWER: Int = 0x0030
        const val CONSUMER_MENU: Int = 0x0040
        const val CONSUMER_CH_UP: Int = 0x009C
        const val CONSUMER_CH_DOWN: Int = 0x009D
        const val CONSUMER_PLAY_PAUSE: Int = 0x00CD
        const val CONSUMER_VOICE_COMMAND: Int = 0x00CF
        const val CONSUMER_MUTE: Int = 0x00E2
        const val CONSUMER_VOL_UP: Int = 0x00E9
        const val CONSUMER_VOL_DOWN: Int = 0x00EA
        const val CONSUMER_AC_SEARCH: Int = 0x0221
        const val CONSUMER_HOME: Int = 0x0223
        const val CONSUMER_BACK: Int = 0x0224

        // Composite HID Report Descriptor:
        // Report 1 = Boot-compatible Keyboard (8 bytes)
        // Report 2 = Consumer Control 16-bit usage (2 bytes)
        // Report 3 = Relative Mouse X/Y + Buttons (3 bytes)
        private val HID_REPORT_DESCRIPTOR = byteArrayOf(
            // --- Report ID 1: Keyboard ---
            0x05.toByte(), 0x01.toByte(), // Usage Page (Generic Desktop)
            0x09.toByte(), 0x06.toByte(), // Usage (Keyboard)
            0xA1.toByte(), 0x01.toByte(), // Collection (Application)
            0x85.toByte(), 0x01.toByte(), //   Report ID (1)
            0x05.toByte(), 0x07.toByte(), //   Usage Page (Keyboard/Keypad)
            0x19.toByte(), 0xE0.toByte(), //   Usage Minimum (224)
            0x29.toByte(), 0xE7.toByte(), //   Usage Maximum (231)
            0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
            0x25.toByte(), 0x01.toByte(), //   Logical Maximum (1)
            0x75.toByte(), 0x01.toByte(), //   Report Size (1)
            0x95.toByte(), 0x08.toByte(), //   Report Count (8)
            0x81.toByte(), 0x02.toByte(), //   Input (Data, Variable, Absolute)
            0x95.toByte(), 0x01.toByte(), //   Report Count (1)
            0x75.toByte(), 0x08.toByte(), //   Report Size (8)
            0x81.toByte(), 0x01.toByte(), //   Input (Constant)
            0x95.toByte(), 0x06.toByte(), //   Report Count (6)
            0x75.toByte(), 0x08.toByte(), //   Report Size (8)
            0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
            0x26.toByte(), 0xFF.toByte(), 0x00.toByte(), // Logical Maximum (255)
            0x05.toByte(), 0x07.toByte(), //   Usage Page (Keyboard/Keypad)
            0x19.toByte(), 0x00.toByte(), //   Usage Minimum (0)
            0x2A.toByte(), 0xFF.toByte(), 0x00.toByte(), // Usage Maximum (255)
            0x81.toByte(), 0x00.toByte(), //   Input (Data, Array)
            0xC0.toByte(),                // End Collection

            // --- Report ID 2: Consumer Control (Volume, Mute, Power, Home, Back, Channels) ---
            0x05.toByte(), 0x0C.toByte(), // Usage Page (Consumer)
            0x09.toByte(), 0x01.toByte(), // Usage (Consumer Control)
            0xA1.toByte(), 0x01.toByte(), // Collection (Application)
            0x85.toByte(), 0x02.toByte(), //   Report ID (2)
            0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
            0x26.toByte(), 0xFF.toByte(), 0x03.toByte(), // Logical Maximum (1023)
            0x19.toByte(), 0x00.toByte(), //   Usage Minimum (0)
            0x2A.toByte(), 0xFF.toByte(), 0x03.toByte(), // Usage Maximum (1023)
            0x75.toByte(), 0x10.toByte(), //   Report Size (16)
            0x95.toByte(), 0x01.toByte(), //   Report Count (1)
            0x81.toByte(), 0x00.toByte(), //   Input (Data, Array)
            0xC0.toByte(),                // End Collection

            // --- Report ID 3: Relative Mouse ---
            0x05.toByte(), 0x01.toByte(), // Usage Page (Generic Desktop)
            0x09.toByte(), 0x02.toByte(), // Usage (Mouse)
            0xA1.toByte(), 0x01.toByte(), // Collection (Application)
            0x09.toByte(), 0x01.toByte(), //   Usage (Pointer)
            0xA1.toByte(), 0x00.toByte(), //   Collection (Physical)
            0x85.toByte(), 0x03.toByte(), //     Report ID (3)
            0x05.toByte(), 0x09.toByte(), //     Usage Page (Button)
            0x19.toByte(), 0x01.toByte(), //     Usage Minimum (Button 1)
            0x29.toByte(), 0x03.toByte(), //     Usage Maximum (Button 3)
            0x15.toByte(), 0x00.toByte(), //     Logical Minimum (0)
            0x25.toByte(), 0x01.toByte(), //     Logical Maximum (1)
            0x95.toByte(), 0x03.toByte(), //     Report Count (3)
            0x75.toByte(), 0x01.toByte(), //     Report Size (1)
            0x81.toByte(), 0x02.toByte(), //     Input (Data, Variable, Absolute)
            0x95.toByte(), 0x01.toByte(), //     Report Count (1)
            0x75.toByte(), 0x05.toByte(), //     Report Size (5)
            0x81.toByte(), 0x01.toByte(), //     Input (Constant)
            0x05.toByte(), 0x01.toByte(), //     Usage Page (Generic Desktop)
            0x09.toByte(), 0x30.toByte(), //     Usage (X)
            0x09.toByte(), 0x31.toByte(), //     Usage (Y)
            0x15.toByte(), 0x81.toByte(), //     Logical Minimum (-127)
            0x25.toByte(), 0x7F.toByte(), //     Logical Maximum (127)
            0x75.toByte(), 0x08.toByte(), //     Report Size (8)
            0x95.toByte(), 0x02.toByte(), //     Report Count (2)
            0x81.toByte(), 0x06.toByte(), //     Input (Data, Variable, Relative)
            0xC0.toByte(),                //   End Collection
            0xC0.toByte()                 // End Collection
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val btExecutor = Executors.newSingleThreadExecutor()
    private val typingExecutor = Executors.newSingleThreadExecutor()
    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private var hidDevice: BluetoothHidDevice? = null
    private var connectedHost: BluetoothDevice? = null
    private var isProxyRequested = false
    private var isAppRegistered = false

    fun isHidSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && bluetoothAdapter != null

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun hasRequiredPermissions(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val connectGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
            val scanGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
            val advertiseGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ) == PackageManager.PERMISSION_GRANTED
            return connectGranted && scanGranted && advertiseGranted
        }
        return true
    }

    fun isConnected(): Boolean = connectedHost != null && hidDevice != null

    @SuppressLint("MissingPermission")
    fun getConnectedDeviceName(): String? = connectedHost?.name ?: connectedHost?.address

    @SuppressLint("MissingPermission")
    fun getBondedDevices(): List<BluetoothDevice> {
        if (!hasRequiredPermissions()) return emptyList()
        return try {
            bluetoothAdapter?.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun start() {
        if (!isHidSupported()) {
            notifyState(ConnectionState.UNAVAILABLE)
            return
        }
        if (!hasRequiredPermissions()) {
            notifyState(ConnectionState.PERMISSION_REQUIRED)
            return
        }
        if (!isBluetoothEnabled()) {
            notifyState(ConnectionState.DISCONNECTED)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            requestHidProfileProxy()
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val device = hidDevice
        if (device != null) {
            try {
                if (hasRequiredPermissions()) {
                    connectedHost?.let { host ->
                        device.disconnect(host)
                    }
                    if (isAppRegistered) {
                        device.unregisterApp()
                    }
                }
            } catch (_: SecurityException) {
                // Ignore if permissions were revoked
            } finally {
                try {
                    bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, device)
                } catch (_: Exception) {
                    // Ignore close errors
                }
            }
        }
        hidDevice = null
        connectedHost = null
        isAppRegistered = false
        isProxyRequested = false
        notifyState(ConnectionState.DISCONNECTED)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice): Boolean {
        val hid = hidDevice ?: return false
        if (!hasRequiredPermissions()) {
            notifyState(ConnectionState.PERMISSION_REQUIRED)
            return false
        }
        return try {
            notifyState(ConnectionState.CONNECTING, device.name ?: device.address)
            hid.connect(device)
        } catch (e: SecurityException) {
            notifyError(e.message ?: "Bluetooth permission error")
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    fun disconnect() {
        val hid = hidDevice ?: return
        val host = connectedHost ?: return
        if (!hasRequiredPermissions()) return
        try {
            hid.disconnect(host)
        } catch (e: SecurityException) {
            notifyError(e.message ?: "Bluetooth permission error")
        }
    }

    fun sendKeyTap(keyCode: Byte, modifier: Byte = MOD_NONE): Boolean {
        if (!sendKeyDown(keyCode, modifier)) return false
        mainHandler.postDelayed({ sendKeyUp() }, 45L)
        return true
    }

    @SuppressLint("MissingPermission")
    fun sendKeyDown(keyCode: Byte, modifier: Byte = MOD_NONE): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        if (!hasRequiredPermissions()) return false
        val report = byteArrayOf(modifier, 0x00, keyCode, 0x00, 0x00, 0x00, 0x00, 0x00)
        return try {
            hid.sendReport(host, REPORT_ID_KEYBOARD, report)
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun sendKeyUp(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        if (!hasRequiredPermissions()) return false
        val release = byteArrayOf(0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        return try {
            hid.sendReport(host, REPORT_ID_KEYBOARD, release)
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Converts a typed string into sequential Bluetooth HID keyboard reports
     * (including Left Shift for uppercase letters and shifted symbols).
     */
    fun sendText(text: String, sendEnterAfter: Boolean = false): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !isConnected()) return false
        if (!hasRequiredPermissions()) return false

        typingExecutor.execute {
            try {
                for (ch in text) {
                    val mapped = mapCharToHid(ch) ?: continue
                    val (modifier, keyCode) = mapped
                    if (!sendKeyDown(keyCode, modifier)) break
                    Thread.sleep(18L)
                    sendKeyUp()
                    Thread.sleep(18L)
                }
                if (sendEnterAfter && isConnected()) {
                    sendKeyDown(KEY_ENTER, MOD_NONE)
                    Thread.sleep(25L)
                    sendKeyUp()
                }
            } catch (_: InterruptedException) {
                sendKeyUp()
            }
        }
        return true
    }

    private fun mapCharToHid(ch: Char): Pair<Byte, Byte>? {
        return when (ch) {
            in 'a'..'z' -> MOD_NONE to (0x04 + (ch - 'a')).toByte()
            in 'A'..'Z' -> MOD_LEFT_SHIFT to (0x04 + (ch - 'A')).toByte()
            in '1'..'9' -> MOD_NONE to (0x1E + (ch - '1')).toByte()
            '0' -> MOD_NONE to 0x27.toByte()
            ' ' -> MOD_NONE to KEY_SPACE
            '\n' -> MOD_NONE to KEY_ENTER
            '\t' -> MOD_NONE to KEY_TAB
            '!' -> MOD_LEFT_SHIFT to 0x1E.toByte()
            '@' -> MOD_LEFT_SHIFT to 0x1F.toByte()
            '#' -> MOD_LEFT_SHIFT to 0x20.toByte()
            '$' -> MOD_LEFT_SHIFT to 0x21.toByte()
            '%' -> MOD_LEFT_SHIFT to 0x22.toByte()
            '^' -> MOD_LEFT_SHIFT to 0x23.toByte()
            '&' -> MOD_LEFT_SHIFT to 0x24.toByte()
            '*' -> MOD_LEFT_SHIFT to 0x25.toByte()
            '(' -> MOD_LEFT_SHIFT to 0x26.toByte()
            ')' -> MOD_LEFT_SHIFT to 0x27.toByte()
            '-' -> MOD_NONE to 0x2D.toByte()
            '_' -> MOD_LEFT_SHIFT to 0x2D.toByte()
            '=' -> MOD_NONE to 0x2E.toByte()
            '+' -> MOD_LEFT_SHIFT to 0x2E.toByte()
            '[' -> MOD_NONE to 0x2F.toByte()
            '{' -> MOD_LEFT_SHIFT to 0x2F.toByte()
            ']' -> MOD_NONE to 0x30.toByte()
            '}' -> MOD_LEFT_SHIFT to 0x30.toByte()
            '\\' -> MOD_NONE to 0x31.toByte()
            '|' -> MOD_LEFT_SHIFT to 0x31.toByte()
            ';' -> MOD_NONE to 0x33.toByte()
            ':' -> MOD_LEFT_SHIFT to 0x33.toByte()
            '\'' -> MOD_NONE to 0x34.toByte()
            '"' -> MOD_LEFT_SHIFT to 0x34.toByte()
            '`' -> MOD_NONE to 0x35.toByte()
            '~' -> MOD_LEFT_SHIFT to 0x35.toByte()
            ',' -> MOD_NONE to 0x36.toByte()
            '<' -> MOD_LEFT_SHIFT to 0x36.toByte()
            '.' -> MOD_NONE to 0x37.toByte()
            '>' -> MOD_LEFT_SHIFT to 0x37.toByte()
            '/' -> MOD_NONE to 0x38.toByte()
            '?' -> MOD_LEFT_SHIFT to 0x38.toByte()
            else -> null
        }
    }

    @SuppressLint("MissingPermission")
    fun sendConsumerTap(usage: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        if (!hasRequiredPermissions()) return false

        val lo = (usage and 0xFF).toByte()
        val hi = ((usage shr 8) and 0xFF).toByte()
        return try {
            val sent = hid.sendReport(host, REPORT_ID_CONSUMER, byteArrayOf(lo, hi))
            if (sent) {
                mainHandler.postDelayed({
                    try {
                        hid.sendReport(host, REPORT_ID_CONSUMER, byteArrayOf(0x00, 0x00))
                    } catch (_: SecurityException) {
                        // Ignore
                    }
                }, 45L)
            }
            sent
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun sendMouseMove(dx: Int, dy: Int): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        if (!hasRequiredPermissions()) return false

        val clampedX = dx.coerceIn(-127, 127).toByte()
        val clampedY = dy.coerceIn(-127, 127).toByte()
        if (clampedX == 0.toByte() && clampedY == 0.toByte()) return true

        return try {
            hid.sendReport(host, REPORT_ID_MOUSE, byteArrayOf(0x00, clampedX, clampedY))
        } catch (_: SecurityException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun sendMouseClick(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val hid = hidDevice ?: return false
        val host = connectedHost ?: return false
        if (!hasRequiredPermissions()) return false

        return try {
            val down = hid.sendReport(host, REPORT_ID_MOUSE, byteArrayOf(0x01, 0x00, 0x00))
            if (down) {
                mainHandler.postDelayed({
                    try {
                        hid.sendReport(host, REPORT_ID_MOUSE, byteArrayOf(0x00, 0x00, 0x00))
                    } catch (_: SecurityException) {
                        // Ignore
                    }
                }, 45L)
            }
            down
        } catch (_: SecurityException) {
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun requestHidProfileProxy() {
        val currentHid = hidDevice
        if (currentHid != null) {
            if (!isAppRegistered) {
                registerHidApp(currentHid)
            } else if (connectedHost != null) {
                notifyState(ConnectionState.CONNECTED, getConnectedDeviceName())
            } else {
                notifyState(ConnectionState.REGISTERED)
            }
            return
        }
        if (isProxyRequested) return
        isProxyRequested = true

        val ok = bluetoothAdapter?.getProfileProxy(
            context.applicationContext,
            profileListener,
            BluetoothProfile.HID_DEVICE
        ) ?: false

        if (!ok) {
            isProxyRequested = false
            notifyState(ConnectionState.UNAVAILABLE)
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            isProxyRequested = false
            if (profile == BluetoothProfile.HID_DEVICE && proxy is BluetoothHidDevice) {
                hidDevice = proxy
                registerHidApp(proxy)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                connectedHost = null
                isAppRegistered = false
                isProxyRequested = false
                notifyState(ConnectionState.DISCONNECTED)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @SuppressLint("MissingPermission")
    private fun registerHidApp(proxy: BluetoothHidDevice) {
        if (!hasRequiredPermissions()) {
            notifyState(ConnectionState.PERMISSION_REQUIRED)
            return
        }
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Mi Control",
            "Mi TV Wireless Remote & Air Mouse",
            "Mi Control",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            HID_REPORT_DESCRIPTOR
        )
        val qosOut = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
            800,
            9,
            0,
            11250,
            BluetoothHidDeviceAppQosSettings.MAX
        )

        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                isAppRegistered = registered
                if (registered) {
                    if (pluggedDevice != null && connectedHost == null) {
                        connectedHost = pluggedDevice
                        notifyState(
                            ConnectionState.CONNECTED,
                            pluggedDevice.name ?: pluggedDevice.address
                        )
                    } else if (connectedHost == null) {
                        notifyState(ConnectionState.REGISTERED)
                    }
                } else {
                    connectedHost = null
                    notifyState(ConnectionState.DISCONNECTED)
                }
            }

            override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        connectedHost = device
                        notifyState(ConnectionState.CONNECTED, device.name ?: device.address)
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        notifyState(ConnectionState.CONNECTING, device.name ?: device.address)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (connectedHost?.address == device.address) {
                            connectedHost = null
                        }
                        notifyState(
                            if (isAppRegistered) ConnectionState.REGISTERED
                            else ConnectionState.DISCONNECTED
                        )
                    }
                }
            }
        }

        try {
            val registeredNow = proxy.registerApp(sdp, null, qosOut, btExecutor, callback)
            if (!registeredNow) {
                notifyState(ConnectionState.DISCONNECTED)
            }
        } catch (e: SecurityException) {
            notifyError(e.message ?: "Bluetooth permission denied")
        }
    }

    private fun notifyState(state: ConnectionState, deviceName: String? = null) {
        mainHandler.post { listener.onStateChanged(state, deviceName) }
    }

    private fun notifyError(message: String) {
        mainHandler.post { listener.onError(message) }
    }
}
