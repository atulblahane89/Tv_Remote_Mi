package com.example.miirremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.ConsumerIrManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.graphics.toColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.TextViewCompat
import com.example.R
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), SensorEventListener, BluetoothHidController.Listener {

    private enum class ControlMode(val key: String) {
        BT("bt"),
        IR("ir");

        companion object {
            fun fromKey(key: String?): ControlMode? = entries.firstOrNull { it.key == key }
        }
    }

    private enum class ActiveTab { REMOTE, TOUCHPAD, SETTINGS }

    private enum class AppTheme(val key: String) {
        LIGHT("light"),
        DARK("dark");

        companion object {
            fun fromKey(key: String?): AppTheme = entries.firstOrNull { it.key == key } ?: LIGHT
        }
    }

    private enum class IrProfile(val key: String) {
        XIAOMI_36K("xiaomi_36k"),
        NEC_38K("nec_38k");

        companion object {
            fun fromKey(key: String?): IrProfile = entries.firstOrNull { it.key == key } ?: XIAOMI_36K
        }
    }

    private data class SavedDevice(
        val id: String,
        val name: String,
        val mode: ControlMode,
        val irProfile: TvIrPresets.TvIrProfile = TvIrPresets.presets.first()
    )

    private enum class RemoteCommand {
        POWER,
        PLAY_PAUSE,
        MUTE,
        VOL_UP,
        VOL_DOWN,
        UP,
        DOWN,
        LEFT,
        RIGHT,
        OK,
        MENU_LONG_OK,
        BACK,
        HOME
    }

    companion object {
        private const val PREFS_NAME = "mi_control_prefs"
        private const val KEY_APP_THEME = "app_theme_key"
        private const val KEY_CONTROL_MODE = "control_mode_key"
        private const val KEY_IR_PROFILE = "ir_profile_key"
        private const val KEY_SAVED_DEVICES = "saved_devices_json"
        private const val KEY_ACTIVE_DEVICE_ID = "active_device_id"
        private const val KEY_AIR_SENSITIVITY = "air_mouse_sensitivity"
        private const val KEY_AIR_DEADZONE = "air_mouse_deadzone"

        // Haptic buzz duration (~25 ms)
        private const val HAPTIC_DURATION_MS = 25L

        // Gyroscope Tilt IR cooldown (prevents double-skipping)
        private const val GYRO_IR_COOLDOWN_MS = 260L

        // Long-press OK threshold (Projectivy Launcher menus)
        private const val LONG_PRESS_HOLD_MS = 650L

        // Carrier frequencies
        private const val XIAOMI_IR_FREQ_HZ = 36000
        private const val NEC_IR_FREQ_HZ = 38000
        private const val XIAOMI_TIME_UNIT_US = 290

        // =========================================================================================
        // PLACEHOLDER MICROSECOND IR PULSE ARRAYS AT 38000 Hz (NEC Format)
        // Swap any of these arrays with your captured Mi TV / soundbar microsecond pulse timings
        // (alternating [ON, OFF, ON, OFF, ...]) or switch IR Code Format in Settings.
        // =========================================================================================
        private const val MI_DEV_MAIN = 0x86
        private const val MI_DEV_POWER = 0x3C

        private val IR_38K_POWER = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x01)
        private val IR_38K_PLAY_PAUSE = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x1A)
        private val IR_38K_MUTE = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0xA1)
        private val IR_38K_VOL_UP = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x0E)
        private val IR_38K_VOL_DOWN = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x0F)
        private val IR_38K_UP = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x05)
        private val IR_38K_DOWN = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x06)
        private val IR_38K_LEFT = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x0B)
        private val IR_38K_RIGHT = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x0C)
        private val IR_38K_OK = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x0D)
        private val IR_38K_MENU = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x09)
        private val IR_38K_BACK = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x08)
        private val IR_38K_HOME = buildNec38kPlaceholderPattern(MI_DEV_MAIN, 0x07)

        // Xiaomi Mi TV (36 kHz RC-MM-variant) pulse patterns
        private val IR_XIAOMI_POWER = buildXiaomiIrPattern(MI_DEV_POWER, 0xCC, repeats = 3)
        private val IR_XIAOMI_PLAY_PAUSE = buildXiaomiIrPattern(MI_DEV_MAIN, 0x1A)
        private val IR_XIAOMI_MUTE = buildXiaomiIrPattern(MI_DEV_MAIN, 0xA1)
        private val IR_XIAOMI_VOL_UP = buildXiaomiIrPattern(MI_DEV_MAIN, 0x0E)
        private val IR_XIAOMI_VOL_DOWN = buildXiaomiIrPattern(MI_DEV_MAIN, 0x0F)
        private val IR_XIAOMI_UP = buildXiaomiIrPattern(MI_DEV_MAIN, 0x05)
        private val IR_XIAOMI_DOWN = buildXiaomiIrPattern(MI_DEV_MAIN, 0x06)
        private val IR_XIAOMI_LEFT = buildXiaomiIrPattern(MI_DEV_MAIN, 0x0B)
        private val IR_XIAOMI_RIGHT = buildXiaomiIrPattern(MI_DEV_MAIN, 0x0C)
        private val IR_XIAOMI_OK = buildXiaomiIrPattern(MI_DEV_MAIN, 0x0D)
        private val IR_XIAOMI_MENU = buildXiaomiIrPattern(MI_DEV_MAIN, 0x09)
        private val IR_XIAOMI_BACK = buildXiaomiIrPattern(MI_DEV_MAIN, 0x08)
        private val IR_XIAOMI_HOME = buildXiaomiIrPattern(MI_DEV_MAIN, 0x07)

        private fun buildNec38kPlaceholderPattern(address: Int, command: Int): IntArray {
            val pulses = ArrayList<Int>(68)
            // NEC 38 kHz leader pulse: 9000 us mark, 4500 us space
            pulses.add(9000)
            pulses.add(4500)

            fun appendByteLsb(byteVal: Int) {
                for (bit in 0 until 8) {
                    pulses.add(562)
                    pulses.add(if (((byteVal shr bit) and 1) == 1) 1687 else 562)
                }
            }

            appendByteLsb(address and 0xFF)
            appendByteLsb((address.inv()) and 0xFF)
            appendByteLsb(command and 0xFF)
            appendByteLsb((command.inv()) and 0xFF)

            // Trailing stop pulse + inter-frame gap
            pulses.add(562)
            pulses.add(39000)
            return pulses.toIntArray()
        }

        private fun buildXiaomiIrPattern(device: Int, function: Int, repeats: Int = 2): IntArray {
            val checksum = ((device shr 4) xor (device and 0x0F) xor (function shr 4) xor (function and 0x0F)) and 0x0F
            val frameBits = ((device and 0xFF) shl 12) or ((function and 0xFF) shl 4) or checksum
            val mark = 2 * XIAOMI_TIME_UNIT_US
            val pulses = ArrayList<Int>(repeats * 24)

            repeat(repeats) { index ->
                pulses.add(1000)
                pulses.add(mark)
                for (shift in 18 downTo 0 step 2) {
                    val symbol = (frameBits shr shift) and 0x03
                    pulses.add(mark)
                    pulses.add((2 + symbol) * XIAOMI_TIME_UNIT_US)
                }
                pulses.add(mark)
                pulses.add(if (index < repeats - 1) 20000 else 30000)
            }
            return pulses.toIntArray()
        }
    }

    // Hardware & Controllers
    private var irManager: ConsumerIrManager? = null
    private var hasIrEmitter: Boolean = false
    private lateinit var btController: BluetoothHidController
    private var sensorManager: SensorManager? = null
    private var gyroSensor: Sensor? = null

    // State
    private var currentTheme: AppTheme = AppTheme.LIGHT
    private var currentMode: ControlMode = ControlMode.IR
    private var currentIrProfile: TvIrPresets.TvIrProfile = TvIrPresets.presets.first()
    private var rc5Toggle: Boolean = false
    private var activeTab: ActiveTab = ActiveTab.REMOTE
    private var btState: BluetoothHidController.ConnectionState =
        BluetoothHidController.ConnectionState.DISCONNECTED
    private var btDeviceName: String? = null
    private var pendingBondConnectAddress: String? = null
    private var bondReceiverRegistered: Boolean = false
    private val bondStateReceiver = object : android.content.BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
            val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }) ?: return
            val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
            val targetAddr = pendingBondConnectAddress ?: return
            if (device.address != targetAddr) return

            if (bondState == BluetoothDevice.BOND_BONDED) {
                pendingBondConnectAddress = null
                Toast.makeText(this@MainActivity, "Paired! Connecting to ${device.name ?: device.address}…", Toast.LENGTH_SHORT).show()
                mainHandler.postDelayed({ btController.connect(device) }, 300L)
            } else if (bondState == BluetoothDevice.BOND_NONE) {
                pendingBondConnectAddress = null
                Toast.makeText(this@MainActivity, "Pairing failed or cancelled.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private var isAirMouseEnabled: Boolean = false
    private var airMouseSensitivity: Float = 22f
    private var airMouseDeadzone: Float = 0.08f
    private var filteredOmegaX: Float = 0f
    private var filteredOmegaY: Float = 0f
    private var lastGyroIrTimeMs: Long = 0L

    private val savedDevices = mutableListOf<SavedDevice>()
    private var activeDeviceId: String = "default_living_room"

    // Voice recognition state
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceListening: Boolean = false
    private var voiceLastPartialText: String = ""

    private val mainHandler = Handler(Looper.getMainLooper())

    // Views
    private lateinit var rootFrame: FrameLayout
    private lateinit var rootContainer: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var bottomNav: LinearLayout
    private lateinit var bottomNavDivider: View

    private lateinit var panelRemote: View
    private lateinit var panelTouchpad: View
    private lateinit var panelSettings: View

    // Remote Header & Voice
    private lateinit var remoteStatusPill: LinearLayout
    private lateinit var statusDot: View
    private lateinit var tvActiveDeviceName: TextView
    private lateinit var btnPower: ImageButton
    private lateinit var btnSpeak: ImageButton

    // Touchpad
    private lateinit var cardAirMouse: LinearLayout
    private lateinit var tvAirMouseLabel: TextView
    private lateinit var switchAirMouse: SwitchCompat
    private lateinit var layoutAirMouseTuning: LinearLayout
    private lateinit var tvSensLabel: TextView
    private lateinit var tvSensValue: TextView
    private lateinit var seekAirSensitivity: android.widget.SeekBar
    private lateinit var tvSmoothLabel: TextView
    private lateinit var tvSmoothValue: TextView
    private lateinit var seekAirDeadzone: android.widget.SeekBar
    private lateinit var touchpadArea: View

    // Native Keyboard Overlay
    private lateinit var keyboardOverlayScrim: View
    private lateinit var keyboardInputCard: View
    private lateinit var etTvInput: EditText

    // Settings
    private lateinit var tvSettingsTitle: TextView
    private lateinit var cardTheme: LinearLayout
    private lateinit var tvThemeCardTitle: TextView
    private lateinit var themeToggleContainer: LinearLayout
    private lateinit var btnThemeLight: TextView
    private lateinit var btnThemeDark: TextView

    private lateinit var cardConnection: LinearLayout
    private lateinit var tvConnectionCardTitle: TextView
    private lateinit var tvSettingsConnectionStatus: TextView
    private lateinit var modeToggleContainer: LinearLayout
    private lateinit var btnModeBt: TextView
    private lateinit var btnModeIr: TextView
    private lateinit var btnPairBluetooth: AppCompatButton
    private lateinit var rowIrProfile: LinearLayout
    private lateinit var tvIrProfileTitle: TextView
    private lateinit var tvIrProfileValue: TextView
    private lateinit var btnScanIrCodes: AppCompatButton

    private lateinit var cardSavedDevices: LinearLayout
    private lateinit var tvSavedDevicesTitle: TextView
    private lateinit var savedDevicesContainer: LinearLayout
    private lateinit var savedDevicesDivider: View
    private lateinit var btnAddDevice: TextView
    private lateinit var tvAppVersionFooter: TextView

    // Bottom Navigation Tabs
    private lateinit var iconTabRemote: ImageView
    private lateinit var labelTabRemote: TextView
    private lateinit var iconTabTouchpad: ImageView
    private lateinit var labelTabTouchpad: TextView
    private lateinit var iconTabSettings: ImageView
    private lateinit var labelTabSettings: TextView

    private val keyboardBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            hideKeyboardBar()
        }
    }

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        if (allGranted) {
            btController.start()
            showBluetoothPairingDialog()
        } else {
            Toast.makeText(this, R.string.toast_bt_permission_denied, Toast.LENGTH_SHORT).show()
            updateStatusUi()
        }
    }

    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (btController.isBluetoothEnabled()) {
            btController.start()
            showBluetoothPairingDialog()
        }
        updateStatusUi()
    }

    private val recordAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, R.string.toast_mic_permission_denied, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        setContentView(R.layout.activity_main)

        initHardware()
        bindViews()
        applyWindowInsets()
        restorePreferences()
        setupRemoteControls()
        setupTouchpadControls()
        setupKeyboardInputBar()
        setupSettingsControls()
        setupBottomNavigation()
        onBackPressedDispatcher.addCallback(this, keyboardBackCallback)
        registerBondReceiverSafe()

        if (currentMode == ControlMode.BT) {
            ensureBtStarted()
        }
        applyThemeUi(save = false)
        updateModeToggleUi()
        renderSavedDevices()
        updateStatusUi()
        selectTab(ActiveTab.REMOTE, withHaptic = false)
        playLaunchSplashAnimation()
    }

    private fun playLaunchSplashAnimation() {
        val splash = findViewById<View>(R.id.splashOverlay) ?: return
        splash.alpha = 1f
        splash.scaleX = 1f
        splash.scaleY = 1f
        splash.visibility = View.VISIBLE
        mainHandler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            splash.animate()
                .alpha(0f)
                .scaleX(1.04f)
                .scaleY(1.04f)
                .setDuration(380L)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    splash.visibility = View.GONE
                }
                .start()
        }, 900L)
    }

    private fun pulseStatusDot() {
        statusDot.animate().cancel()
        statusDot.scaleX = 1f
        statusDot.scaleY = 1f
        statusDot.animate()
            .scaleX(1.75f)
            .scaleY(1.75f)
            .setDuration(85L)
            .withEndAction {
                statusDot.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(140L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            .start()
    }

    private fun showQuickTvSwitcherDialog() {
        val labels = Array(savedDevices.size + 1) { idx ->
            if (idx < savedDevices.size) {
                val dev = savedDevices[idx]
                val tag = if (dev.mode == ControlMode.BT) "BT" else "IR · ${dev.irProfile.brand}"
                "${dev.name} ($tag)"
            } else {
                "Manage TVs in Settings…"
            }
        }
        val activeIdx = savedDevices.indexOfFirst { it.id == activeDeviceId }.coerceAtLeast(-1)
        AlertDialog.Builder(this)
            .setTitle("Switch TV")
            .setSingleChoiceItems(labels, activeIdx) { dialog, which ->
                dialog.dismiss()
                if (which < savedDevices.size) {
                    val chosen = savedDevices[which]
                    activeDeviceId = chosen.id
                    currentIrProfile = chosen.irProfile
                    saveDevicesToPrefs()
                    if (chosen.mode == ControlMode.IR && !hasIrEmitter) {
                        Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
                    } else {
                        switchConnectionMode(chosen.mode, save = true)
                    }
                    renderSavedDevices()
                    updateStatusUi()
                } else {
                    selectTab(ActiveTab.SETTINGS, withHaptic = false)
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (currentMode == ControlMode.BT && btController.hasRequiredPermissions() && btController.isBluetoothEnabled()) {
            btController.start()
        }
        updateGyroListenerState()
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
        cancelVoiceListening()
        btController.sendKeyUp()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        sensorManager?.unregisterListener(this)
        speechRecognizer?.destroy()
        speechRecognizer = null
        btController.stop()
        if (bondReceiverRegistered) {
            try {
                unregisterReceiver(bondStateReceiver)
            } catch (_: Exception) {
            }
            bondReceiverRegistered = false
        }
    }

    private fun registerBondReceiverSafe() {
        if (bondReceiverRegistered) return
        val filter = android.content.IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(bondStateReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(bondStateReceiver, filter)
            }
            bondReceiverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun initHardware() {
        irManager = getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
        hasIrEmitter = irManager?.hasIrEmitter() == true
        btController = BluetoothHidController(this, this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    }

    private fun bindViews() {
        rootFrame = findViewById(R.id.rootFrame)
        rootContainer = findViewById(R.id.rootContainer)
        contentContainer = findViewById(R.id.contentContainer)
        bottomNav = findViewById(R.id.bottomNav)
        bottomNavDivider = findViewById(R.id.bottomNavDivider)

        panelRemote = findViewById(R.id.panelRemote)
        panelTouchpad = findViewById(R.id.panelTouchpad)
        panelSettings = findViewById(R.id.panelSettings)

        remoteStatusPill = findViewById(R.id.remoteStatusPill)
        statusDot = findViewById(R.id.statusDot)
        tvActiveDeviceName = findViewById(R.id.tvActiveDeviceName)
        btnPower = findViewById(R.id.btnPower)
        btnSpeak = findViewById(R.id.btnSpeak)

        cardAirMouse = findViewById(R.id.cardAirMouse)
        tvAirMouseLabel = findViewById(R.id.tvAirMouseLabel)
        switchAirMouse = findViewById(R.id.switchAirMouse)
        layoutAirMouseTuning = findViewById(R.id.layoutAirMouseTuning)
        tvSensLabel = findViewById(R.id.tvSensLabel)
        tvSensValue = findViewById(R.id.tvSensValue)
        seekAirSensitivity = findViewById(R.id.seekAirSensitivity)
        tvSmoothLabel = findViewById(R.id.tvSmoothLabel)
        tvSmoothValue = findViewById(R.id.tvSmoothValue)
        seekAirDeadzone = findViewById(R.id.seekAirDeadzone)
        touchpadArea = findViewById(R.id.touchpadArea)

        keyboardOverlayScrim = findViewById(R.id.keyboardOverlayScrim)
        keyboardInputCard = findViewById(R.id.keyboardInputCard)
        etTvInput = findViewById(R.id.etTvInput)

        tvSettingsTitle = findViewById(R.id.tvSettingsTitle)
        cardTheme = findViewById(R.id.cardTheme)
        tvThemeCardTitle = findViewById(R.id.tvThemeCardTitle)
        themeToggleContainer = findViewById(R.id.themeToggleContainer)
        btnThemeLight = findViewById(R.id.btnThemeLight)
        btnThemeDark = findViewById(R.id.btnThemeDark)

        cardConnection = findViewById(R.id.cardConnection)
        tvConnectionCardTitle = findViewById(R.id.tvConnectionCardTitle)
        tvSettingsConnectionStatus = findViewById(R.id.tvSettingsConnectionStatus)
        modeToggleContainer = findViewById(R.id.modeToggleContainer)
        btnModeBt = findViewById(R.id.btnModeBt)
        btnModeIr = findViewById(R.id.btnModeIr)
        btnPairBluetooth = findViewById(R.id.btnPairBluetooth)
        rowIrProfile = findViewById(R.id.rowIrProfile)
        tvIrProfileTitle = findViewById(R.id.tvIrProfileTitle)
        tvIrProfileValue = findViewById(R.id.tvIrProfileValue)
        btnScanIrCodes = findViewById(R.id.btnScanIrCodes)

        cardSavedDevices = findViewById(R.id.cardSavedDevices)
        tvSavedDevicesTitle = findViewById(R.id.tvSavedDevicesTitle)
        savedDevicesContainer = findViewById(R.id.savedDevicesContainer)
        savedDevicesDivider = findViewById(R.id.savedDevicesDivider)
        btnAddDevice = findViewById(R.id.btnAddDevice)
        tvAppVersionFooter = findViewById(R.id.tvAppVersionFooter)

        iconTabRemote = findViewById(R.id.iconTabRemote)
        labelTabRemote = findViewById(R.id.labelTabRemote)
        iconTabTouchpad = findViewById(R.id.iconTabTouchpad)
        labelTabTouchpad = findViewById(R.id.labelTabTouchpad)
        iconTabSettings = findViewById(R.id.iconTabSettings)
        labelTabSettings = findViewById(R.id.labelTabSettings)
    }

    private fun applyWindowInsets() {
        val bottomNavInitialBottom = bottomNav.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            contentContainer.setPadding(0, bars.top, 0, 0)
            bottomNav.setPadding(
                bottomNav.paddingLeft,
                bottomNav.paddingTop,
                bottomNav.paddingRight,
                bottomNavInitialBottom + bars.bottom
            )
            keyboardOverlayScrim.setPadding(
                0,
                bars.top,
                0,
                maxOf(ime.bottom, bars.bottom)
            )
            insets
        }
    }

    private fun restorePreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        currentTheme = AppTheme.fromKey(prefs.getString(KEY_APP_THEME, AppTheme.LIGHT.key))
        airMouseSensitivity = prefs.getFloat(KEY_AIR_SENSITIVITY, 22f).coerceIn(5f, 60f)
        airMouseDeadzone = prefs.getFloat(KEY_AIR_DEADZONE, 0.08f).coerceIn(0f, 0.30f)
        val legacyProfileKey = prefs.getString(KEY_IR_PROFILE, IrProfile.XIAOMI_36K.key)
        val defaultIrProfile = TvIrPresets.findById(legacyProfileKey)
        currentIrProfile = defaultIrProfile

        val defaultMode = if (hasIrEmitter) ControlMode.IR else ControlMode.BT
        val savedMode = ControlMode.fromKey(prefs.getString(KEY_CONTROL_MODE, null))
        currentMode = when {
            savedMode == ControlMode.IR && !hasIrEmitter -> ControlMode.BT
            savedMode != null -> savedMode
            else -> defaultMode
        }

        // Load Saved Devices (seed default Living Room Mi TV if empty)
        savedDevices.clear()
        val rawJson = prefs.getString(KEY_SAVED_DEVICES, null)
        if (!rawJson.isNullOrBlank()) {
            try {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    val mode = ControlMode.fromKey(obj.optString("mode")) ?: ControlMode.BT
                    val profile = deserializeIrProfile(obj.optJSONObject("irProfile")) ?: defaultIrProfile
                    if (id.isNotBlank() && name.isNotBlank()) {
                        savedDevices.add(SavedDevice(id, name, mode, profile))
                    }
                }
            } catch (_: Exception) {
                savedDevices.clear()
            }
        }
        if (savedDevices.isEmpty()) {
            savedDevices.add(
                SavedDevice(
                    id = "default_living_room",
                    name = getString(R.string.default_device_name),
                    mode = currentMode,
                    irProfile = defaultIrProfile
                )
            )
            saveDevicesToPrefs()
        }

        activeDeviceId = prefs.getString(KEY_ACTIVE_DEVICE_ID, savedDevices.first().id)
            ?: savedDevices.first().id
        if (savedDevices.none { it.id == activeDeviceId }) {
            activeDeviceId = savedDevices.first().id
        }
        currentIrProfile = getActiveDevice().irProfile
    }

    private fun serializeIrProfile(profile: TvIrPresets.TvIrProfile): JSONObject {
        val codesObj = JSONObject()
        for ((btn, cmd) in profile.codes) {
            codesObj.put(btn.key, cmd)
        }
        return JSONObject().apply {
            put("id", profile.id)
            put("brand", profile.brand)
            put("name", profile.name)
            put("protocol", profile.protocol.key)
            put("address", profile.address)
            if (profile.powerAddressOverride != null) {
                put("powerAddressOverride", profile.powerAddressOverride)
            }
            put("codes", codesObj)
        }
    }

    private fun deserializeIrProfile(obj: JSONObject?): TvIrPresets.TvIrProfile? {
        if (obj == null) return null
        val id = obj.optString("id").ifBlank { return null }
        val brand = obj.optString("brand", "Custom TV")
        val name = obj.optString("name", id)
        val protocol = IrCodec.IrProtocol.fromKey(obj.optString("protocol"))
        val address = obj.optInt("address", 0)
        val pwrOverride = if (obj.has("powerAddressOverride")) obj.optInt("powerAddressOverride") else null
        val codesObj = obj.optJSONObject("codes")
        val codes = mutableMapOf<TvIrPresets.TvButton, Int>()
        if (codesObj != null) {
            for (btn in TvIrPresets.TvButton.entries) {
                if (codesObj.has(btn.key)) {
                    codes[btn] = codesObj.optInt(btn.key)
                }
            }
        }
        if (codes.isEmpty()) {
            return TvIrPresets.findById(id)
        }
        return TvIrPresets.TvIrProfile(id, brand, name, protocol, address, codes, pwrOverride)
    }

    private fun saveDevicesToPrefs() {
        val arr = JSONArray()
        for (device in savedDevices) {
            arr.put(
                JSONObject().apply {
                    put("id", device.id)
                    put("name", device.name)
                    put("mode", device.mode.key)
                    put("irProfile", serializeIrProfile(device.irProfile))
                }
            )
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_SAVED_DEVICES, arr.toString())
            putString(KEY_ACTIVE_DEVICE_ID, activeDeviceId)
        }
    }

    private fun applyProfileToActiveDevice(profile: TvIrPresets.TvIrProfile) {
        currentIrProfile = profile
        val idx = savedDevices.indexOfFirst { it.id == activeDeviceId }
        if (idx >= 0) {
            val existing = savedDevices[idx]
            val newName = if (isPlaceholderDeviceName(existing.name)) {
                "${profile.brand} TV"
            } else {
                existing.name
            }
            savedDevices[idx] = existing.copy(name = newName, mode = ControlMode.IR, irProfile = profile)
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_IR_PROFILE, profile.id)
        }
        saveDevicesToPrefs()
        updateModeToggleUi()
        renderSavedDevices()
        updateStatusUi()
    }

    private fun isPlaceholderDeviceName(name: String): Boolean {
        val trimmed = name.trim()
        return trimmed.isEmpty() ||
            trimmed.equals("Connect to my TV", ignoreCase = true) ||
            trimmed.equals("Living Room Mi TV", ignoreCase = true)
    }

    private fun showConnectToMyTvDialog() {
        val options = arrayOf(
            "Bluetooth (HID) — Pair / Scan Nearby TV",
            "Infrared (IR) — Pick Brand / Scan TV",
            "Manage Saved TVs in Settings…"
        )
        AlertDialog.Builder(this)
            .setTitle("Connect to my TV")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> handleBluetoothPairClick()
                    1 -> {
                        if (!hasIrEmitter) {
                            Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
                        } else {
                            switchConnectionMode(ControlMode.IR, save = true)
                            showIrProfileDialog()
                        }
                    }
                    2 -> selectTab(ActiveTab.SETTINGS, withHaptic = false)
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun getActiveDevice(): SavedDevice =
        savedDevices.firstOrNull { it.id == activeDeviceId } ?: savedDevices.first()

    @SuppressLint("ClickableViewAccessibility")
    private fun setupRemoteControls() {
        findViewById<View>(R.id.remoteStatusPill).setOnClickListener {
            performHaptic()
            val activeName = getActiveDevice().name
            if (isPlaceholderDeviceName(activeName)) {
                showConnectToMyTvDialog()
            } else if (savedDevices.size > 1) {
                showQuickTvSwitcherDialog()
            } else {
                showConnectToMyTvDialog()
            }
        }

        btnPower.setOnClickListener { dispatchCommand(RemoteCommand.POWER) }
        findViewById<View>(R.id.btnUp).setOnClickListener { dispatchCommand(RemoteCommand.UP) }
        findViewById<View>(R.id.btnDown).setOnClickListener { dispatchCommand(RemoteCommand.DOWN) }
        findViewById<View>(R.id.btnLeft).setOnClickListener { dispatchCommand(RemoteCommand.LEFT) }
        findViewById<View>(R.id.btnRight).setOnClickListener { dispatchCommand(RemoteCommand.RIGHT) }

        findViewById<View>(R.id.btnBack).setOnClickListener { dispatchCommand(RemoteCommand.BACK) }
        findViewById<View>(R.id.btnPlayPause).setOnClickListener { dispatchCommand(RemoteCommand.PLAY_PAUSE) }
        findViewById<View>(R.id.btnMute).setOnClickListener { dispatchCommand(RemoteCommand.MUTE) }
        findViewById<View>(R.id.btnVolUp).setOnClickListener { dispatchCommand(RemoteCommand.VOL_UP) }
        findViewById<View>(R.id.btnVolDown).setOnClickListener { dispatchCommand(RemoteCommand.VOL_DOWN) }

        // Center Analog Joystick: directional drag + repeat, tap OK, long-press OK
        val joystickControl = findViewById<JoystickControlView>(R.id.joystickControl)
        var joystickHoldingBtEnter = false
        var joystickBtHoldStartMs = 0L
        val releaseBtLongOkRunnable = Runnable {
            if (joystickHoldingBtEnter) {
                btController.sendKeyUp()
                joystickHoldingBtEnter = false
            }
        }

        joystickControl.listener = object : JoystickControlView.Listener {
            override fun onDirectionStep(direction: JoystickControlView.Direction) {
                val cmd = when (direction) {
                    JoystickControlView.Direction.UP -> RemoteCommand.UP
                    JoystickControlView.Direction.DOWN -> RemoteCommand.DOWN
                    JoystickControlView.Direction.LEFT -> RemoteCommand.LEFT
                    JoystickControlView.Direction.RIGHT -> RemoteCommand.RIGHT
                }
                dispatchCommand(cmd)
            }

            override fun onOkTap() {
                dispatchCommand(RemoteCommand.OK)
            }

            override fun onOkLongPressTriggered() {
                performHaptic()
                if (currentMode == ControlMode.IR) {
                    sendIrCommand(RemoteCommand.MENU_LONG_OK)
                    Toast.makeText(this@MainActivity, R.string.toast_long_ok_menu, Toast.LENGTH_SHORT).show()
                } else if (btController.isConnected()) {
                    mainHandler.removeCallbacks(releaseBtLongOkRunnable)
                    joystickBtHoldStartMs = SystemClock.elapsedRealtime()
                    joystickHoldingBtEnter = btController.sendKeyDown(BluetoothHidController.KEY_ENTER)
                    Toast.makeText(this@MainActivity, R.string.toast_long_ok_menu, Toast.LENGTH_SHORT).show()
                } else {
                    joystickHoldingBtEnter = false
                    Toast.makeText(this@MainActivity, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
                }
            }

            override fun onOkLongPressReleased() {
                if (joystickHoldingBtEnter) {
                    val elapsed = SystemClock.elapsedRealtime() - joystickBtHoldStartMs
                    val remaining = (LONG_PRESS_HOLD_MS - elapsed).coerceAtLeast(0L)
                    if (remaining == 0L) {
                        btController.sendKeyUp()
                        joystickHoldingBtEnter = false
                    } else {
                        mainHandler.postDelayed(releaseBtLongOkRunnable, remaining)
                    }
                }
            }
        }

        setupHoldToSpeakButton()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupHoldToSpeakButton() {
        val voiceTimeoutRunnable = Runnable {
            if (isVoiceListening) {
                val fallback = voiceLastPartialText.trim()
                cancelVoiceListening()
                if (fallback.isNotEmpty()) {
                    sendRecognizedVoiceToTv(fallback)
                } else {
                    Toast.makeText(this, R.string.toast_voice_no_speech, Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnSpeak.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    performHaptic()

                    if (currentMode == ControlMode.IR) {
                        Toast.makeText(this, R.string.toast_voice_bt_required, Toast.LENGTH_SHORT).show()
                        return@setOnTouchListener true
                    }
                    if (!btController.isConnected()) {
                        Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
                        return@setOnTouchListener true
                    }
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED
                    ) {
                        view.isPressed = false
                        recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        return@setOnTouchListener true
                    }
                    if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                        Toast.makeText(this, R.string.toast_speech_unavailable, Toast.LENGTH_SHORT).show()
                        return@setOnTouchListener true
                    }

                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    mainHandler.removeCallbacks(voiceTimeoutRunnable)
                    voiceLastPartialText = ""
                    startVoiceListening(voiceTimeoutRunnable)
                    true
                }

                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    if (!isVoiceListening) {
                        view.performClick()
                        return@setOnTouchListener true
                    }
                    speechRecognizer?.stopListening()
                    mainHandler.postDelayed(voiceTimeoutRunnable, 2200L)
                    view.performClick()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    mainHandler.removeCallbacks(voiceTimeoutRunnable)
                    cancelVoiceListening()
                    true
                }

                else -> false
            }
        }
    }

    private fun startVoiceListening(timeoutRunnable: Runnable) {
        isVoiceListening = true
        setVoiceListeningUi(active = true)

        try {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}

                    override fun onError(error: Int) {
                        mainHandler.removeCallbacks(timeoutRunnable)
                        val fallback = voiceLastPartialText.trim()
                        resetVoiceUi()
                        if (fallback.isNotEmpty()) {
                            sendRecognizedVoiceToTv(fallback)
                        } else if (error != SpeechRecognizer.ERROR_CLIENT) {
                            Toast.makeText(this@MainActivity, R.string.toast_voice_no_speech, Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        mainHandler.removeCallbacks(timeoutRunnable)
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim().orEmpty().ifEmpty { voiceLastPartialText.trim() }
                        resetVoiceUi()
                        if (spoken.isNotEmpty()) {
                            sendRecognizedVoiceToTv(spoken)
                        } else {
                            Toast.makeText(this@MainActivity, R.string.toast_voice_no_speech, Toast.LENGTH_SHORT).show()
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            voiceLastPartialText = partial
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            resetVoiceUi()
            Toast.makeText(this, R.string.toast_speech_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun cancelVoiceListening() {
        if (!isVoiceListening && speechRecognizer == null) return
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
            // Ignore cleanup errors
        }
        resetVoiceUi()
    }

    private fun resetVoiceUi() {
        isVoiceListening = false
        voiceLastPartialText = ""
        setVoiceListeningUi(active = false)
    }

    private fun setVoiceListeningUi(active: Boolean) {
        if (active) {
            ImageViewCompat.setImageTintList(
                btnSpeak,
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_green))
            )
            btnSpeak.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
        } else {
            ImageViewCompat.setImageTintList(
                btnSpeak,
                ColorStateList.valueOf(ContextCompat.getColor(this, R.color.text_primary))
            )
            btnSpeak.animate().scaleX(1f).scaleY(1f).setDuration(120L).start()
        }
    }

    private fun sendRecognizedVoiceToTv(spokenText: String) {
        val cleaned = spokenText.trim()
        if (cleaned.isEmpty()) return
        if (!btController.isConnected()) {
            Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
            return
        }
        btController.sendText(cleaned, sendEnterAfter = true)
        Toast.makeText(this, getString(R.string.toast_voice_sent_fmt, cleaned), Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouchpadControls() {
        findViewById<View>(R.id.btnTouchBack).setOnClickListener { dispatchCommand(RemoteCommand.BACK) }
        findViewById<View>(R.id.btnTouchHome).setOnClickListener { dispatchCommand(RemoteCommand.HOME) }
        findViewById<View>(R.id.btnTouchVolDown).setOnClickListener { dispatchCommand(RemoteCommand.VOL_DOWN) }
        findViewById<View>(R.id.btnTouchVolUp).setOnClickListener { dispatchCommand(RemoteCommand.VOL_UP) }
        findViewById<View>(R.id.btnOpenKeyboard).setOnClickListener { openKeyboardBar() }

        switchAirMouse.setOnCheckedChangeListener { _, isChecked ->
            performHaptic()
            if (isChecked && gyroSensor == null) {
                switchAirMouse.isChecked = false
                Toast.makeText(this, R.string.toast_gyro_unavailable, Toast.LENGTH_SHORT).show()
                return@setOnCheckedChangeListener
            }
            isAirMouseEnabled = isChecked
            val activeTrackColor = "#22C55E".toColorInt()
            val inactiveTrackColor = (if (currentTheme == AppTheme.LIGHT) "#B8B4AE" else "#52504E").toColorInt()
            switchAirMouse.trackTintList = ColorStateList.valueOf(
                if (isChecked) activeTrackColor else inactiveTrackColor
            )
            updateGyroListenerState()
        }

        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop.toFloat()
        val irDragStepPx = resources.displayMetrics.density * 34f
        val cursorScale = 2.2f / resources.displayMetrics.density

        var downX = 0f
        var downY = 0f
        var lastX = 0f
        var lastY = 0f
        var accumX = 0f
        var accumY = 0f
        var irAnchorX = 0f
        var irAnchorY = 0f
        var lastIrStepMs = 0L
        var movedPastSlop = false
        var holdTriggered = false
        var holdingBtEnter = false
        var btHoldStartMs = 0L

        val releaseBtHoldRunnable = Runnable {
            if (holdingBtEnter) {
                btController.sendKeyUp()
                holdingBtEnter = false
            }
        }

        val padHoldRunnable = Runnable {
            if (!movedPastSlop) {
                holdTriggered = true
                performHaptic()
                if (currentMode == ControlMode.BT) {
                    if (btController.isConnected()) {
                        mainHandler.removeCallbacks(releaseBtHoldRunnable)
                        btHoldStartMs = SystemClock.elapsedRealtime()
                        holdingBtEnter = btController.sendKeyDown(BluetoothHidController.KEY_ENTER)
                    } else {
                        Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    sendIrCommand(RemoteCommand.MENU_LONG_OK)
                }
            }
        }

        touchpadArea.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    lastX = event.x
                    lastY = event.y
                    accumX = 0f
                    accumY = 0f
                    irAnchorX = event.x
                    irAnchorY = event.y
                    movedPastSlop = false
                    holdTriggered = false
                    holdingBtEnter = false
                    mainHandler.postDelayed(padHoldRunnable, LONG_PRESS_HOLD_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dist = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                    if (dist > touchSlop && !movedPastSlop) {
                        movedPastSlop = true
                        mainHandler.removeCallbacks(padHoldRunnable)
                    }

                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    lastX = event.x
                    lastY = event.y

                    if (movedPastSlop && !holdTriggered) {
                        if (currentMode == ControlMode.BT && isAirMouseEnabled) {
                            accumX += dx * cursorScale
                            accumY += dy * cursorScale
                            val sendX = accumX.toInt()
                            val sendY = accumY.toInt()
                            if (sendX != 0 || sendY != 0) {
                                accumX -= sendX
                                accumY -= sendY
                                btController.sendMouseMove(sendX, sendY)
                            }
                        } else {
                            val now = SystemClock.elapsedRealtime()
                            val totalDx = event.x - irAnchorX
                            val totalDy = event.y - irAnchorY
                            val stepCooldownMs = if (currentMode == ControlMode.BT) 170L else 220L
                            if ((abs(totalDx) >= irDragStepPx || abs(totalDy) >= irDragStepPx) &&
                                now - lastIrStepMs >= stepCooldownMs
                            ) {
                                lastIrStepMs = now
                                irAnchorX = event.x
                                irAnchorY = event.y
                                if (abs(totalDx) > abs(totalDy)) {
                                    if (totalDx > 0) dispatchCommand(RemoteCommand.RIGHT)
                                    else dispatchCommand(RemoteCommand.LEFT)
                                } else {
                                    if (totalDy > 0) dispatchCommand(RemoteCommand.DOWN)
                                    else dispatchCommand(RemoteCommand.UP)
                                }
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(padHoldRunnable)
                    if (holdTriggered) {
                        if (holdingBtEnter) {
                            val remaining = (LONG_PRESS_HOLD_MS - (SystemClock.elapsedRealtime() - btHoldStartMs))
                                .coerceAtLeast(0L)
                            if (remaining == 0L) {
                                btController.sendKeyUp()
                                holdingBtEnter = false
                            } else {
                                mainHandler.postDelayed(releaseBtHoldRunnable, remaining)
                            }
                        }
                    } else if (!movedPastSlop) {
                        if (currentMode == ControlMode.BT && isAirMouseEnabled) {
                            performHaptic()
                            if (!btController.sendMouseClick()) {
                                Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            dispatchCommand(RemoteCommand.OK)
                        }
                    } else if (currentMode == ControlMode.BT && !btController.isConnected()) {
                        Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
                    }
                    view.performClick()
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(padHoldRunnable)
                    if (holdingBtEnter) {
                        btController.sendKeyUp()
                        holdingBtEnter = false
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun setupKeyboardInputBar() {
        keyboardOverlayScrim.setOnClickListener { hideKeyboardBar() }

        findViewById<View>(R.id.btnClearText).setOnClickListener {
            performHaptic()
            etTvInput.setText("")
        }

        findViewById<View>(R.id.btnHidBackspace).setOnClickListener {
            performHaptic()
            if (currentMode == ControlMode.IR) {
                Toast.makeText(this, R.string.toast_ir_keyboard_hint, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (!btController.sendKeyTap(BluetoothHidController.KEY_BACKSPACE)) {
                Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<View>(R.id.btnSendText).setOnClickListener { sendTypedTextToTv() }

        etTvInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                sendTypedTextToTv()
                true
            } else {
                false
            }
        }
    }

    private fun openKeyboardBar() {
        performHaptic()
        if (currentMode == ControlMode.IR) {
            Toast.makeText(this, R.string.toast_ir_keyboard_hint, Toast.LENGTH_SHORT).show()
        }

        keyboardOverlayScrim.visibility = View.VISIBLE
        keyboardBackCallback.isEnabled = true

        keyboardInputCard.translationY = resources.displayMetrics.density * 72f
        keyboardInputCard.animate()
            .translationY(0f)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        etTvInput.requestFocus()
        etTvInput.post {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showSoftInput(etTvInput, InputMethodManager.SHOW_IMPLICIT)
            WindowInsetsControllerCompat(window, etTvInput).show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun hideKeyboardBar() {
        keyboardBackCallback.isEnabled = false
        etTvInput.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etTvInput.windowToken, 0)
        WindowInsetsControllerCompat(window, etTvInput).hide(WindowInsetsCompat.Type.ime())
        keyboardOverlayScrim.visibility = View.GONE
    }

    private fun sendTypedTextToTv() {
        performHaptic()
        if (currentMode == ControlMode.IR) {
            Toast.makeText(this, R.string.toast_ir_keyboard_hint, Toast.LENGTH_SHORT).show()
            return
        }
        if (!btController.isConnected()) {
            Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
            return
        }

        val text = etTvInput.text.toString()
        if (text.isEmpty()) {
            btController.sendKeyTap(BluetoothHidController.KEY_ENTER)
            return
        }

        if (btController.sendText(text, sendEnterAfter = true)) {
            etTvInput.setText("")
        } else {
            Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupSettingsControls() {
        btnThemeLight.setOnClickListener {
            performHaptic()
            if (currentTheme != AppTheme.LIGHT) {
                currentTheme = AppTheme.LIGHT
                applyThemeUi(save = true)
            }
        }

        btnThemeDark.setOnClickListener {
            performHaptic()
            if (currentTheme != AppTheme.DARK) {
                currentTheme = AppTheme.DARK
                applyThemeUi(save = true)
            }
        }

        btnModeBt.setOnClickListener {
            performHaptic()
            switchConnectionMode(ControlMode.BT, save = true)
        }

        btnModeIr.setOnClickListener {
            performHaptic()
            switchConnectionMode(ControlMode.IR, save = true)
        }

        findViewById<View>(R.id.btnPairBluetooth).setOnClickListener {
            performHaptic()
            handleBluetoothPairClick()
        }

        rowIrProfile.setOnClickListener {
            performHaptic()
            showIrProfileDialog()
        }

        btnScanIrCodes.setOnClickListener {
            performHaptic()
            showIrScannerDialog()
        }

        findViewById<View>(R.id.btnAddDevice).setOnClickListener {
            performHaptic()
            showAddDeviceDialog()
        }
    }

    private fun switchConnectionMode(target: ControlMode, save: Boolean) {
        if (target == ControlMode.IR && !hasIrEmitter) {
            Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (target == ControlMode.BT && !btController.isHidSupported()) {
            Toast.makeText(this, R.string.toast_bt_unsupported, Toast.LENGTH_SHORT).show()
            return
        }

        currentMode = target
        if (save) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(KEY_CONTROL_MODE, target.key)
            }
        }
        if (target == ControlMode.BT) {
            ensureBtStarted()
        }
        updateModeToggleUi()
        updateStatusUi()
        updateGyroListenerState()
    }

    private fun applyThemeUi(save: Boolean) {
        val isLight = currentTheme == AppTheme.LIGHT

        if (save) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                putString(KEY_APP_THEME, currentTheme.key)
            }
        }

        val bgColor = ContextCompat.getColor(this, if (isLight) R.color.bg_light else R.color.bg_dark)
        val navBgColor = ContextCompat.getColor(this, if (isLight) R.color.surface_nav_light else R.color.surface_dark)
        val dividerColor = ContextCompat.getColor(this, if (isLight) R.color.border_light else R.color.border_dark)
        val primaryText = ContextCompat.getColor(this, if (isLight) R.color.text_on_light_primary else R.color.text_primary)
        val secondaryText = ContextCompat.getColor(this, if (isLight) R.color.text_on_light_secondary else R.color.text_secondary)
        val cardRes = if (isLight) R.drawable.bg_card_light else R.drawable.bg_card_dark

        rootContainer.setBackgroundColor(bgColor)
        window.decorView.setBackgroundColor(bgColor)
        bottomNav.setBackgroundColor(navBgColor)
        bottomNavDivider.setBackgroundColor(dividerColor)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight
            isAppearanceLightNavigationBars = isLight
        }

        // Remote header (crisp tappable pill + monochrome Power button)
        val density = resources.displayMetrics.density
        remoteStatusPill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 24f
            setColor(ContextCompat.getColor(this@MainActivity, if (isLight) R.color.surface_light else R.color.surface_dark))
            setStroke((density * 1f).roundToInt().coerceAtLeast(1), dividerColor)
        }
        tvActiveDeviceName.setTextColor(primaryText)

        // Touchpad card
        cardAirMouse.setBackgroundResource(cardRes)
        tvAirMouseLabel.setTextColor(primaryText)
        TextViewCompat.setCompoundDrawableTintList(tvAirMouseLabel, ColorStateList.valueOf(primaryText))
        tvSensLabel.setTextColor(secondaryText)
        tvSensValue.setTextColor(primaryText)
        tvSmoothLabel.setTextColor(secondaryText)
        tvSmoothValue.setTextColor(primaryText)
        val coral = ContextCompat.getColor(this, R.color.power_red)
        val trackColor = ContextCompat.getColor(this, if (isLight) R.color.text_on_light_primary else R.color.white)
        seekAirSensitivity.progressTintList = ColorStateList.valueOf(trackColor)
        seekAirSensitivity.thumbTintList = ColorStateList.valueOf(coral)
        seekAirDeadzone.progressTintList = ColorStateList.valueOf(trackColor)
        seekAirDeadzone.thumbTintList = ColorStateList.valueOf(coral)
        if (!isAirMouseEnabled) {
            switchAirMouse.trackTintList = ColorStateList.valueOf(
                (if (isLight) "#B8B4AE" else "#52504E").toColorInt()
            )
        }

        // Settings cards & text
        tvSettingsTitle.setTextColor(primaryText)
        TextViewCompat.setCompoundDrawableTintList(tvSettingsTitle, ColorStateList.valueOf(primaryText))
        cardTheme.setBackgroundResource(cardRes)
        tvThemeCardTitle.setTextColor(primaryText)
        cardConnection.setBackgroundResource(cardRes)
        tvConnectionCardTitle.setTextColor(primaryText)
        tvSettingsConnectionStatus.setTextColor(secondaryText)
        tvIrProfileTitle.setTextColor(secondaryText)
        tvIrProfileValue.setTextColor(primaryText)
        cardSavedDevices.setBackgroundResource(cardRes)
        tvSavedDevicesTitle.setTextColor(primaryText)
        savedDevicesDivider.setBackgroundColor(dividerColor)
        btnAddDevice.setTextColor(primaryText)
        TextViewCompat.setCompoundDrawableTintList(btnAddDevice, ColorStateList.valueOf(primaryText))
        tvAppVersionFooter.setTextColor(secondaryText)

        btnPairBluetooth.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 14f
            setColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isLight) R.color.surface_light_subtle else R.color.surface_dark_elevated
                )
            )
        }
        btnPairBluetooth.setTextColor(primaryText)

        btnScanIrCodes.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 14f
            setColor(
                ContextCompat.getColor(
                    this@MainActivity,
                    if (isLight) R.color.surface_light_subtle else R.color.surface_dark_elevated
                )
            )
        }
        btnScanIrCodes.setTextColor(primaryText)

        styleSegmentedContainer(themeToggleContainer, isLight)
        styleSegmentedButton(btnThemeLight, selected = isLight, isLight = isLight)
        styleSegmentedButton(btnThemeDark, selected = !isLight, isLight = isLight)

        updateModeToggleUi()
        renderSavedDevices()
        selectTab(activeTab, withHaptic = false)
    }

    private fun styleSegmentedContainer(container: LinearLayout, isLight: Boolean) {
        val density = resources.displayMetrics.density
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = density * 14f
            setColor(ContextCompat.getColor(this@MainActivity, if (isLight) R.color.surface_light_subtle else R.color.bg_dark))
        }
    }

    private fun styleSegmentedButton(button: TextView, selected: Boolean, isLight: Boolean) {
        val density = resources.displayMetrics.density
        if (selected) {
            button.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = density * 11f
                setColor(ContextCompat.getColor(this@MainActivity, if (isLight) R.color.surface_light else R.color.surface_dark_elevated))
            }
            button.elevation = density * 2f
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isLight) R.color.text_on_light_primary else R.color.text_primary
                )
            )
        } else {
            button.background = null
            button.elevation = 0f
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isLight) R.color.text_on_light_secondary else R.color.text_secondary
                )
            )
        }
    }

    private fun updateModeToggleUi() {
        val isLight = currentTheme == AppTheme.LIGHT
        styleSegmentedContainer(modeToggleContainer, isLight)
        styleSegmentedButton(btnModeBt, selected = currentMode == ControlMode.BT, isLight = isLight)
        styleSegmentedButton(btnModeIr, selected = currentMode == ControlMode.IR, isLight = isLight)

        rowIrProfile.visibility = if (currentMode == ControlMode.IR) View.VISIBLE else View.GONE
        btnScanIrCodes.visibility = if (currentMode == ControlMode.IR) View.VISIBLE else View.GONE
        tvIrProfileTitle.setText(R.string.settings_ir_profile_universal)
        tvIrProfileValue.text = currentIrProfile.brand
    }

    private fun renderSavedDevices() {
        savedDevicesContainer.removeAllViews()
        val isLight = currentTheme == AppTheme.LIGHT
        val density = resources.displayMetrics.density
        val primaryText = ContextCompat.getColor(this, if (isLight) R.color.text_on_light_primary else R.color.text_primary)
        val secondaryText = ContextCompat.getColor(this, if (isLight) R.color.text_on_light_secondary else R.color.text_secondary)
        val dividerColor = ContextCompat.getColor(this, if (isLight) R.color.border_light else R.color.border_dark)

        savedDevices.forEachIndexed { index, device ->
            val isActive = device.id == activeDeviceId

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                minimumHeight = (density * 52f).roundToInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(
                    (density * 2f).roundToInt(),
                    (density * 6f).roundToInt(),
                    (density * 2f).roundToInt(),
                    (density * 6f).roundToInt()
                )
                val outValue = TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)
                setBackgroundResource(outValue.resourceId)
            }

            val textStack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val nameTv = TextView(this).apply {
                text = device.name
                setTextColor(primaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            }

            val modeLabel = if (device.mode == ControlMode.BT) {
                getString(R.string.tag_bt)
            } else {
                "${getString(R.string.tag_ir)} · ${device.irProfile.brand}"
            }
            val subtitleTv = TextView(this).apply {
                text = if (isActive) getString(R.string.device_subtitle_active_fmt, modeLabel) else modeLabel
                setTextColor(secondaryText)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            }

            textStack.addView(nameTv)
            textStack.addView(subtitleTv)

            val checkIv = ImageView(this).apply {
                val size = (density * 20f).roundToInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginStart = (density * 12f).roundToInt()
                }
                setImageResource(R.drawable.ic_check)
                ImageViewCompat.setImageTintList(this, ColorStateList.valueOf(primaryText))
                contentDescription = if (isActive) getString(R.string.cd_active_device) else null
                visibility = if (isActive) View.VISIBLE else View.INVISIBLE
            }

            row.addView(textStack)
            row.addView(checkIv)

            row.setOnClickListener {
                performHaptic()
                activeDeviceId = device.id
                currentIrProfile = device.irProfile
                saveDevicesToPrefs()
                if (device.mode == ControlMode.IR && !hasIrEmitter) {
                    Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
                } else {
                    switchConnectionMode(device.mode, save = true)
                }
                renderSavedDevices()
                updateStatusUi()
            }

            row.setOnLongClickListener {
                if (savedDevices.size > 1) {
                    performHaptic()
                    AlertDialog.Builder(this)
                        .setTitle(R.string.dialog_remove_device_title)
                        .setMessage(getString(R.string.dialog_remove_device_msg, device.name))
                        .setPositiveButton(R.string.dialog_remove) { _, _ ->
                            savedDevices.removeAll { it.id == device.id }
                            if (activeDeviceId == device.id) {
                                activeDeviceId = savedDevices.first().id
                            }
                            saveDevicesToPrefs()
                            renderSavedDevices()
                            updateStatusUi()
                        }
                        .setNegativeButton(R.string.dialog_cancel, null)
                        .show()
                    true
                } else {
                    false
                }
            }

            savedDevicesContainer.addView(row)

            if (index < savedDevices.lastIndex) {
                val rowDivider = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (density * 1f).roundToInt().coerceAtLeast(1)
                    )
                    setBackgroundColor(dividerColor)
                }
                savedDevicesContainer.addView(rowDivider)
            }
        }
    }

    private fun showAddDeviceDialog() {
        val density = resources.displayMetrics.density
        val pad = (density * 20f).roundToInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (density * 8f).roundToInt(), pad, 0)
        }

        val nameInput = EditText(this).apply {
            hint = getString(R.string.dialog_add_device_hint)
            setSingleLine(true)
        }

        val modeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = (density * 12f).roundToInt()
            layoutParams = lp
        }

        val rbBt = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.mode_bluetooth_hid)
        }
        val rbIr = RadioButton(this).apply {
            id = View.generateViewId()
            text = getString(R.string.mode_infrared_ir)
        }
        modeGroup.addView(rbBt)
        modeGroup.addView(rbIr)
        if (currentMode == ControlMode.IR) rbIr.isChecked = true else rbBt.isChecked = true

        container.addView(nameInput)
        container.addView(modeGroup)

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_add_device_title)
            .setView(container)
            .setPositiveButton(R.string.dialog_add) { _, _ ->
                val enteredName = nameInput.text.toString().trim()
                if (enteredName.isEmpty()) return@setPositiveButton
                val selectedMode = if (rbIr.isChecked) ControlMode.IR else ControlMode.BT
                val newDevice = SavedDevice(
                    id = "dev_${System.currentTimeMillis()}",
                    name = enteredName,
                    mode = selectedMode,
                    irProfile = currentIrProfile
                )
                savedDevices.add(newDevice)
                activeDeviceId = newDevice.id
                saveDevicesToPrefs()
                if (selectedMode == ControlMode.IR && !hasIrEmitter) {
                    Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
                } else {
                    switchConnectionMode(selectedMode, save = true)
                }
                renderSavedDevices()
                updateStatusUi()
                if (selectedMode == ControlMode.IR && hasIrEmitter) {
                    showIrProfileDialog()
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showIrProfileDialog() {
        val brands = TvIrPresets.brands()
        val labels = Array(brands.size + 1) { index ->
            if (index < brands.size) {
                val count = TvIrPresets.profilesForBrand(brands[index]).size
                "${brands[index]} ($count ${if (count == 1) "model" else "models"})"
            } else {
                getString(R.string.btn_scan_ir_codes)
            }
        }
        val checked = brands.indexOfFirst { it == currentIrProfile.brand }.coerceAtLeast(-1)
        AlertDialog.Builder(this)
            .setTitle("1. Select TV Brand")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                dialog.dismiss()
                if (which < brands.size) {
                    showBrandModelsDialog(brands[which])
                } else {
                    showIrScannerDialog()
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showBrandModelsDialog(brand: String) {
        val models = TvIrPresets.profilesForBrand(brand)
        val labels = models.map { it.name }.toTypedArray()
        var selectedIndex = models.indexOfFirst { it.id == currentIrProfile.id }.coerceAtLeast(0)

        AlertDialog.Builder(this)
            .setTitle("2. $brand — Select Model")
            .setSingleChoiceItems(labels, selectedIndex) { _, which ->
                selectedIndex = which
                // Immediately send Power pulse so the user can test the selected model live
                if (hasIrEmitter) {
                    models[which].codeFor(TvIrPresets.TvButton.POWER)?.let { transmitIrCode(it) }
                }
            }
            .setPositiveButton("Save Model") { _, _ ->
                val chosen = models[selectedIndex]
                applyProfileToActiveDevice(chosen)
                Toast.makeText(
                    this,
                    getString(R.string.toast_scan_saved_fmt, chosen.name, getActiveDevice().name),
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNeutralButton("Scan All Codes") { _, _ ->
                showIrScannerDialog()
            }
            .setNegativeButton("← Brands") { _, _ ->
                showIrProfileDialog()
            }
            .show()
    }

    private fun showIrScannerDialog() {
        if (!hasIrEmitter) {
            Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val candidates = TvIrPresets.buildScanCandidates()
        var index = 0
        val density = resources.displayMetrics.density
        val pad = (density * 20f).roundToInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (density * 12f).roundToInt(), pad, (density * 4f).roundToInt())
        }

        val hintTv = TextView(this).apply {
            setText(R.string.dialog_scan_hint)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val counterTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, (density * 14f).roundToInt(), 0, (density * 2f).roundToInt())
        }
        val labelTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(0, 0, 0, (density * 14f).roundToInt())
        }

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnPrev = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setText(R.string.dialog_scan_prev)
            isAllCaps = false
        }
        val btnTestPower = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f)
            setText(R.string.dialog_scan_test_power)
            isAllCaps = false
        }
        val btnNext = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setText(R.string.dialog_scan_next)
            isAllCaps = false
        }
        navRow.addView(btnPrev)
        navRow.addView(btnTestPower)
        navRow.addView(btnNext)

        val btnTestVol = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (density * 8f).roundToInt()
            }
            setText(R.string.dialog_scan_test_vol)
            isAllCaps = false
        }

        val btnDeepSweep = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (density * 8f).roundToInt()
            }
            text = "Deep Sweep (All 256 Cmds for 1 Address)"
            isAllCaps = false
        }

        var isAutoScanning = false
        val btnAutoScan = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (density * 8f).roundToInt()
            }
            text = "▶ Start Auto-Scan"
            isAllCaps = false
        }

        fun updateUi() {
            val item = candidates[index]
            counterTv.text = "Code ${index + 1} of ${candidates.size} · ${item.profile.protocol.displayName}"
            labelTv.text = item.label
        }

        fun transmitCandidateButton(btn: TvIrPresets.TvButton) {
            val code = candidates[index].profile.codeFor(btn) ?: return
            transmitIrCode(code)
        }

        lateinit var autoScanRunnable: Runnable
        fun stopAutoScan() {
            isAutoScanning = false
            mainHandler.removeCallbacks(autoScanRunnable)
            btnAutoScan.text = "▶ Start Auto-Scan"
        }

        autoScanRunnable = Runnable {
            if (!isAutoScanning) return@Runnable
            index = (index + 1) % candidates.size
            updateUi()
            transmitCandidateButton(TvIrPresets.TvButton.POWER)
            mainHandler.postDelayed(autoScanRunnable, 650L)
        }

        btnAutoScan.setOnClickListener {
            performHaptic()
            if (isAutoScanning) {
                stopAutoScan()
            } else {
                isAutoScanning = true
                btnAutoScan.text = "⏸ Pause Auto-Scan"
                transmitCandidateButton(TvIrPresets.TvButton.POWER)
                mainHandler.postDelayed(autoScanRunnable, 650L)
            }
        }

        btnDeepSweep.setOnClickListener {
            performHaptic()
            stopAutoScan()
            showDeepSweepAddressPicker()
        }

        btnPrev.setOnClickListener {
            performHaptic()
            stopAutoScan()
            index = if (index > 0) index - 1 else candidates.lastIndex
            updateUi()
            transmitCandidateButton(TvIrPresets.TvButton.POWER)
        }
        btnNext.setOnClickListener {
            performHaptic()
            stopAutoScan()
            index = (index + 1) % candidates.size
            updateUi()
            transmitCandidateButton(TvIrPresets.TvButton.POWER)
        }
        btnTestPower.setOnClickListener {
            performHaptic()
            stopAutoScan()
            transmitCandidateButton(TvIrPresets.TvButton.POWER)
        }
        btnTestVol.setOnClickListener {
            performHaptic()
            stopAutoScan()
            transmitCandidateButton(TvIrPresets.TvButton.VOL_UP)
        }

        container.addView(hintTv)
        container.addView(counterTv)
        container.addView(labelTv)
        container.addView(navRow)
        container.addView(btnTestVol)
        container.addView(btnAutoScan)
        container.addView(btnDeepSweep)
        updateUi()

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_scan_title)
            .setView(container)
            .setOnDismissListener { stopAutoScan() }
            .setPositiveButton(R.string.dialog_scan_save) { _, _ ->
                stopAutoScan()
                val selected = candidates[index].profile
                applyProfileToActiveDevice(selected)
                Toast.makeText(
                    this,
                    getString(R.string.toast_scan_saved_fmt, selected.name, getActiveDevice().name),
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNegativeButton(R.string.dialog_cancel) { _, _ -> stopAutoScan() }
            .show()
    }

    private data class DeepSweepTarget(
        val label: String,
        val protocol: IrCodec.IrProtocol,
        val address: Int,
        val maxCmd: Int = 0xFF
    )

    private fun showDeepSweepAddressPicker() {
        val targets = listOf(
            DeepSweepTarget("NEC 0x00 (Universal LED / TCL / Micromax)", IrCodec.IrProtocol.NEC_38K, 0x00),
            DeepSweepTarget("NEC 0x04 (LG / Universal Alt)", IrCodec.IrProtocol.NEC_38K, 0x04),
            DeepSweepTarget("NEC 0x08 (Lloyd / Croma)", IrCodec.IrProtocol.NEC_38K, 0x08),
            DeepSweepTarget("NEC 0x40 (Onida / Panasonic)", IrCodec.IrProtocol.NEC_38K, 0x40),
            DeepSweepTarget("NEC 0xBF (Haier / OEM)", IrCodec.IrProtocol.NEC_38K, 0xBF),
            DeepSweepTarget("NEC 0x02 (Akai / OEM)", IrCodec.IrProtocol.NEC_38K, 0x02),
            DeepSweepTarget("NEC 0x80 (OEM)", IrCodec.IrProtocol.NEC_38K, 0x80),
            DeepSweepTarget("NEC16 0x00FF (Universal 16-bit)", IrCodec.IrProtocol.NEC_EXT_38K, 0x00FF),
            DeepSweepTarget("NEC16 0x40BF (Universal 16-bit)", IrCodec.IrProtocol.NEC_EXT_38K, 0x40BF),
            DeepSweepTarget("NEC16 0xBF00 (Universal OEM)", IrCodec.IrProtocol.NEC_EXT_38K, 0xBF00),
            DeepSweepTarget("NEC16 0x04FB (Universal OEM)", IrCodec.IrProtocol.NEC_EXT_38K, 0x04FB),
            DeepSweepTarget("NEC16 0x20DF (LG / OEM)", IrCodec.IrProtocol.NEC_EXT_38K, 0x20DF),
            DeepSweepTarget("NEC16 0x6E91 (MStar / V56)", IrCodec.IrProtocol.NEC_EXT_38K, 0x6E91),
            DeepSweepTarget("NEC16 0xC03F (OEM)", IrCodec.IrProtocol.NEC_EXT_38K, 0xC03F),
            DeepSweepTarget("Samsung32 0x0707", IrCodec.IrProtocol.SAMSUNG_32, 0x0707),
            DeepSweepTarget("Sony SIRC12 0x01 (128 cmds)", IrCodec.IrProtocol.SONY_SIRC12, 0x01, maxCmd = 0x7F)
        )
        val labels = targets.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Deep Sweep — Pick Address")
            .setItems(labels) { _, which ->
                showDeepSweepRunnerDialog(targets[which])
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showDeepSweepRunnerDialog(target: DeepSweepTarget) {
        if (!hasIrEmitter) {
            Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        var cmd = 0
        var isRunning = false
        val total = target.maxCmd + 1
        val density = resources.displayMetrics.density
        val pad = (density * 20f).roundToInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (density * 12f).roundToInt(), pad, (density * 4f).roundToInt())
        }
        val hintTv = TextView(this).apply {
            text = "Keep TV ON and aim phone at TV. Tap ▶ Sweep (400ms). Stop immediately when TV reacts (Power / Mute / Vol bar / Menu), then note or Save the hex code."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        val statusTv = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(0, (density * 14f).roundToInt(), 0, (density * 12f).roundToInt())
        }

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnPrev = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "◀ -1"
            isAllCaps = false
        }
        val btnFire = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f)
            text = "Send"
            isAllCaps = false
        }
        val btnNext = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "+1 ▶"
            isAllCaps = false
        }
        navRow.addView(btnPrev)
        navRow.addView(btnFire)
        navRow.addView(btnNext)

        val btnToggleSweep = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (density * 8f).roundToInt()
            }
            text = "▶ Start Deep Sweep"
            isAllCaps = false
        }

        fun hexAddr(): String =
            if (target.protocol == IrCodec.IrProtocol.NEC_EXT_38K || target.protocol == IrCodec.IrProtocol.SAMSUNG_32) {
                "0x%04X".format(target.address)
            } else {
                "0x%02X".format(target.address)
            }

        fun updateStatus() {
            statusTv.text = "Addr ${hexAddr()} · Cmd 0x%02X  (%d / %d)".format(cmd, cmd + 1, total)
        }

        fun fireCurrent() {
            val repeats = if (target.protocol == IrCodec.IrProtocol.SONY_SIRC12) 3 else 2
            transmitIrCode(IrCodec.IrCode(target.protocol, target.address, cmd, repeats))
        }

        lateinit var sweepRunnable: Runnable
        fun stopSweep() {
            isRunning = false
            mainHandler.removeCallbacks(sweepRunnable)
            btnToggleSweep.text = "▶ Start Deep Sweep"
        }

        sweepRunnable = Runnable {
            if (!isRunning) return@Runnable
            cmd = (cmd + 1) % total
            updateStatus()
            fireCurrent()
            mainHandler.postDelayed(sweepRunnable, 400L)
        }

        btnPrev.setOnClickListener {
            performHaptic()
            stopSweep()
            cmd = if (cmd > 0) cmd - 1 else target.maxCmd
            updateStatus()
            fireCurrent()
        }
        btnNext.setOnClickListener {
            performHaptic()
            stopSweep()
            cmd = (cmd + 1) % total
            updateStatus()
            fireCurrent()
        }
        btnFire.setOnClickListener {
            performHaptic()
            stopSweep()
            fireCurrent()
        }
        btnToggleSweep.setOnClickListener {
            performHaptic()
            if (isRunning) {
                stopSweep()
            } else {
                isRunning = true
                btnToggleSweep.text = "⏸ Pause Sweep"
                fireCurrent()
                mainHandler.postDelayed(sweepRunnable, 400L)
            }
        }

        container.addView(hintTv)
        container.addView(statusTv)
        container.addView(navRow)
        container.addView(btnToggleSweep)
        updateStatus()

        AlertDialog.Builder(this)
            .setTitle(target.label)
            .setView(container)
            .setOnDismissListener { stopSweep() }
            .setPositiveButton("Save Cmd as Power") { _, _ ->
                stopSweep()
                val updated = currentIrProfile.copy(
                    id = "custom_${target.protocol.key}_${target.address}_$cmd",
                    brand = "Custom",
                    name = "${target.protocol.displayName} ${hexAddr()} · Pwr 0x%02X".format(cmd),
                    protocol = target.protocol,
                    address = target.address,
                    powerAddressOverride = null,
                    codes = currentIrProfile.codes.toMutableMap().apply {
                        put(TvIrPresets.TvButton.POWER, cmd)
                    }
                )
                applyProfileToActiveDevice(updated)
                Toast.makeText(
                    this,
                    "Saved ${hexAddr()} / 0x%02X as Power!".format(cmd),
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNegativeButton(R.string.dialog_cancel) { _, _ -> stopSweep() }
            .show()
    }

    private fun setupBottomNavigation() {
        findViewById<View>(R.id.tabRemote).setOnClickListener { selectTab(ActiveTab.REMOTE, withHaptic = true) }
        findViewById<View>(R.id.tabTouchpad).setOnClickListener { selectTab(ActiveTab.TOUCHPAD, withHaptic = true) }
        findViewById<View>(R.id.tabSettings).setOnClickListener { selectTab(ActiveTab.SETTINGS, withHaptic = true) }
    }

    private fun selectTab(tab: ActiveTab, withHaptic: Boolean) {
        if (withHaptic) performHaptic()
        activeTab = tab

        panelRemote.visibility = if (tab == ActiveTab.REMOTE) View.VISIBLE else View.GONE
        panelTouchpad.visibility = if (tab == ActiveTab.TOUCHPAD) View.VISIBLE else View.GONE
        panelSettings.visibility = if (tab == ActiveTab.SETTINGS) View.VISIBLE else View.GONE

        // Subtle flagship crossfade when switching tabs
        if (withHaptic) {
            val activePanel = when (tab) {
                ActiveTab.REMOTE -> panelRemote
                ActiveTab.TOUCHPAD -> panelTouchpad
                ActiveTab.SETTINGS -> panelSettings
            }
            activePanel.animate().cancel()
            activePanel.alpha = 0f
            activePanel.animate()
                .alpha(1f)
                .setDuration(150L)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        val isLight = currentTheme == AppTheme.LIGHT
        val activeColor = ContextCompat.getColor(
            this,
            if (isLight) R.color.text_on_light_primary else R.color.text_primary
        )
        val inactiveColor = ContextCompat.getColor(
            this,
            if (isLight) R.color.text_on_light_secondary else R.color.text_secondary
        )

        iconTabRemote.setColorFilter(if (tab == ActiveTab.REMOTE) activeColor else inactiveColor)
        labelTabRemote.setTextColor(if (tab == ActiveTab.REMOTE) activeColor else inactiveColor)

        iconTabTouchpad.setColorFilter(if (tab == ActiveTab.TOUCHPAD) activeColor else inactiveColor)
        labelTabTouchpad.setTextColor(if (tab == ActiveTab.TOUCHPAD) activeColor else inactiveColor)

        iconTabSettings.setColorFilter(if (tab == ActiveTab.SETTINGS) activeColor else inactiveColor)
        labelTabSettings.setTextColor(if (tab == ActiveTab.SETTINGS) activeColor else inactiveColor)

        updateGyroListenerState()
    }

    private fun updateGyroListenerState() {
        layoutAirMouseTuning.visibility = if (isAirMouseEnabled) View.VISIBLE else View.GONE
        seekAirSensitivity.progress = (airMouseSensitivity - 5f).roundToInt().coerceIn(0, 55)
        tvSensValue.text = airMouseSensitivity.roundToInt().toString()
        seekAirDeadzone.progress = (airMouseDeadzone * 100f).roundToInt().coerceIn(0, 30)
        tvSmoothValue.text = "%.2f".format(airMouseDeadzone)

        seekAirSensitivity.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                airMouseSensitivity = (5 + progress).toFloat()
                tvSensValue.text = airMouseSensitivity.roundToInt().toString()
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                    putFloat(KEY_AIR_SENSITIVITY, airMouseSensitivity)
                }
            }
        })

        seekAirDeadzone.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                airMouseDeadzone = progress / 100f
                tvSmoothValue.text = "%.2f".format(airMouseDeadzone)
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
                    putFloat(KEY_AIR_DEADZONE, airMouseDeadzone)
                }
            }
        })

        val shouldListen = activeTab == ActiveTab.TOUCHPAD && isAirMouseEnabled && gyroSensor != null
        sensorManager?.unregisterListener(this)
        filteredOmegaX = 0f
        filteredOmegaY = 0f
        if (shouldListen) {
            sensorManager?.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_GYROSCOPE || !isAirMouseEnabled) return
        val rawX = event.values[0]
        val rawY = event.values[1]
        // Exponential low-pass filter for smooth, jitter-free aiming
        val alpha = 0.35f
        filteredOmegaX += alpha * (rawX - filteredOmegaX)
        filteredOmegaY += alpha * (rawY - filteredOmegaY)

        val omegaX = filteredOmegaX
        val omegaY = filteredOmegaY
        val deadzone = airMouseDeadzone
        if (abs(omegaX) < deadzone && abs(omegaY) < deadzone) return

        if (currentMode == ControlMode.BT) {
            if (!btController.isConnected()) return
            val dx = (-omegaY * airMouseSensitivity).roundToInt()
            val dy = (-omegaX * airMouseSensitivity).roundToInt()
            if (dx != 0 || dy != 0) {
                btController.sendMouseMove(dx, dy)
            }
        } else {
            val now = SystemClock.elapsedRealtime()
            if (now - lastGyroIrTimeMs < GYRO_IR_COOLDOWN_MS) return
            val tiltThreshold = 0.85f
            if (abs(omegaY) > abs(omegaX) && abs(omegaY) > tiltThreshold) {
                lastGyroIrTimeMs = now
                if (omegaY < 0f) dispatchCommand(RemoteCommand.RIGHT)
                else dispatchCommand(RemoteCommand.LEFT)
            } else if (abs(omegaX) > tiltThreshold) {
                lastGyroIrTimeMs = now
                if (omegaX < 0f) dispatchCommand(RemoteCommand.DOWN)
                else dispatchCommand(RemoteCommand.UP)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun dispatchCommand(command: RemoteCommand) {
        performHaptic()
        if (currentMode == ControlMode.IR) {
            sendIrCommand(command)
        } else {
            sendBtCommand(command)
        }
    }

    private fun sendIrCommand(command: RemoteCommand) {
        if (!hasIrEmitter) {
            Toast.makeText(this, R.string.toast_ir_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val tvButton = when (command) {
            RemoteCommand.POWER -> TvIrPresets.TvButton.POWER
            RemoteCommand.PLAY_PAUSE -> TvIrPresets.TvButton.PLAY_PAUSE
            RemoteCommand.MUTE -> TvIrPresets.TvButton.MUTE
            RemoteCommand.VOL_UP -> TvIrPresets.TvButton.VOL_UP
            RemoteCommand.VOL_DOWN -> TvIrPresets.TvButton.VOL_DOWN
            RemoteCommand.UP -> TvIrPresets.TvButton.UP
            RemoteCommand.DOWN -> TvIrPresets.TvButton.DOWN
            RemoteCommand.LEFT -> TvIrPresets.TvButton.LEFT
            RemoteCommand.RIGHT -> TvIrPresets.TvButton.RIGHT
            RemoteCommand.OK -> TvIrPresets.TvButton.OK
            RemoteCommand.MENU_LONG_OK -> TvIrPresets.TvButton.MENU
            RemoteCommand.BACK -> TvIrPresets.TvButton.BACK
            RemoteCommand.HOME -> TvIrPresets.TvButton.HOME
        }
        val code = currentIrProfile.codeFor(tvButton) ?: return
        transmitIrCode(code)
    }

    private fun transmitIrCode(code: IrCodec.IrCode) {
        val pattern = IrCodec.encode(code, rc5Toggle = rc5Toggle)
        if (code.protocol == IrCodec.IrProtocol.RC5_36K) {
            rc5Toggle = !rc5Toggle
        }
        val targetFreq = pickIrCarrierFrequency(code.protocol.carrierHz)
        try {
            irManager?.transmit(targetFreq, pattern)
            pulseStatusDot()
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: getString(R.string.toast_ir_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    private fun pickIrCarrierFrequency(preferredHz: Int): Int {
        val ranges = irManager?.carrierFrequencies ?: return preferredHz
        if (ranges.any { preferredHz in it.minFrequency..it.maxFrequency }) {
            return preferredHz
        }
        return NEC_IR_FREQ_HZ
    }

    private fun sendBtCommand(command: RemoteCommand) {
        if (!btController.isConnected()) {
            Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
            return
        }
        val sent = when (command) {
            RemoteCommand.POWER -> btController.sendConsumerTap(BluetoothHidController.CONSUMER_POWER)
            RemoteCommand.PLAY_PAUSE -> btController.sendConsumerTap(BluetoothHidController.CONSUMER_PLAY_PAUSE)
            RemoteCommand.MUTE -> btController.sendConsumerTap(BluetoothHidController.CONSUMER_MUTE)
            RemoteCommand.VOL_UP -> btController.sendConsumerTap(BluetoothHidController.CONSUMER_VOL_UP)
            RemoteCommand.VOL_DOWN -> btController.sendConsumerTap(BluetoothHidController.CONSUMER_VOL_DOWN)
            RemoteCommand.UP -> btController.sendKeyTap(BluetoothHidController.KEY_UP)
            RemoteCommand.DOWN -> btController.sendKeyTap(BluetoothHidController.KEY_DOWN)
            RemoteCommand.LEFT -> btController.sendKeyTap(BluetoothHidController.KEY_LEFT)
            RemoteCommand.RIGHT -> btController.sendKeyTap(BluetoothHidController.KEY_RIGHT)
            RemoteCommand.OK -> btController.sendKeyTap(BluetoothHidController.KEY_ENTER)
            RemoteCommand.MENU_LONG_OK -> btController.sendKeyTap(BluetoothHidController.KEY_MENU)
            RemoteCommand.BACK -> btController.sendKeyTap(BluetoothHidController.KEY_ESCAPE)
            RemoteCommand.HOME -> btController.sendConsumerTap(BluetoothHidController.CONSUMER_HOME)
        }
        if (!sent) {
            Toast.makeText(this, R.string.toast_bt_not_connected, Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureBtStarted() {
        if (!btController.isHidSupported()) {
            btState = BluetoothHidController.ConnectionState.UNAVAILABLE
            updateStatusUi()
            return
        }
        if (!btController.hasRequiredPermissions()) {
            btState = BluetoothHidController.ConnectionState.PERMISSION_REQUIRED
            updateStatusUi()
            requestBtRuntimePermissions()
            return
        }
        if (!btController.isBluetoothEnabled()) {
            btState = BluetoothHidController.ConnectionState.DISCONNECTED
            updateStatusUi()
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        btController.start()
    }

    private fun requestBtRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            btPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE
                )
            )
        }
    }

    private fun handleBluetoothPairClick() {
        if (!btController.isHidSupported()) {
            Toast.makeText(this, R.string.toast_bt_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        if (!btController.hasRequiredPermissions()) {
            requestBtRuntimePermissions()
            return
        }
        if (!btController.isBluetoothEnabled()) {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return
        }
        if (currentMode != ControlMode.BT) {
            switchConnectionMode(ControlMode.BT, save = true)
        } else {
            btController.start()
        }
        showBluetoothPairingDialog()
    }

    @SuppressLint("MissingPermission")
    private fun showBluetoothPairingDialog(ignoreConnectedGate: Boolean = false) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Please turn on Bluetooth first.", Toast.LENGTH_SHORT).show()
            return
        }

        val localAddress = try { adapter.address } catch (_: SecurityException) { null }
        val localName = try { adapter.name } catch (_: SecurityException) { null }

        fun isSelfDevice(dev: BluetoothDevice): Boolean {
            val addr = dev.address
            val name = dev.name
            if (!localAddress.isNullOrBlank() && localAddress != "02:00:00:00:00:00" && addr == localAddress) {
                return true
            }
            if (!localName.isNullOrBlank() && !name.isNullOrBlank() && name.equals(localName, ignoreCase = true)) {
                return true
            }
            return false
        }

        val deviceList = mutableListOf<BluetoothDevice>()
        val labelList = mutableListOf<String>()
        val seenAddresses = mutableSetOf<String>()

        // Show only the currently connected device (if any) + live nearby/available devices from discovery
        val connectedName = if (btController.isConnected()) btController.getConnectedDeviceName() else null
        if (connectedName != null) {
            for (dev in btController.getBondedDevices()) {
                val addr = dev.address ?: continue
                if (isSelfDevice(dev)) continue
                val display = dev.name?.takeIf { it.isNotBlank() } ?: addr
                if (display == connectedName || addr == connectedName) {
                    if (seenAddresses.add(addr)) {
                        deviceList.add(dev)
                        labelList.add("$display · Connected")
                    }
                    break
                }
            }
        }

        val density = resources.displayMetrics.density
        val pad = (density * 16f).roundToInt()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (density * 8f).roundToInt(), pad, 0)
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (density * 8f).roundToInt())
        }
        val scanSpinner = android.widget.ProgressBar(this).apply {
            val size = (density * 16f).roundToInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (density * 8f).roundToInt()
            }
            isIndeterminate = true
        }
        val statusTv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = if (connectedName != null) {
                "Connected to $connectedName · Scanning…"
            } else {
                "Scanning available Bluetooth devices…\nLong-press any device to remove."
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        statusRow.addView(scanSpinner)
        statusRow.addView(statusTv)

        val listAdapter = android.widget.ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            labelList
        )
        val listView = android.widget.ListView(this).apply {
            this.adapter = listAdapter
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (density * 260f).roundToInt()
            )
        }

        container.addView(statusRow)
        container.addView(listView)

        var dialogRef: AlertDialog? = null
        var receiverRegistered = false

        val discoveryReceiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothDevice.ACTION_FOUND -> {
                        val found: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                        } else {
                            @Suppress("DEPRECATION")
                            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                        }
                        if (found != null) {
                            val addr = found.address ?: return
                            val name = found.name?.takeIf { it.isNotBlank() } ?: return
                            if (isSelfDevice(found)) return
                            if (seenAddresses.add(addr)) {
                                deviceList.add(found)
                                labelList.add("$name · Nearby")
                                listAdapter.notifyDataSetChanged()
                            }
                        }
                    }

                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        scanSpinner.visibility = View.GONE
                        statusTv.text = if (deviceList.isEmpty()) {
                            "No devices found. Tap Rescan or Make Discoverable."
                        } else {
                            "Found ${deviceList.size} device(s). Tap to pair · Long-press to remove."
                        }
                    }
                }
            }
        }

        fun stopDiscoverySafe() {
            try {
                if (adapter.isDiscovering) adapter.cancelDiscovery()
            } catch (_: SecurityException) {
            }
        }

        fun startDiscoverySafe() {
            stopDiscoverySafe()
            scanSpinner.visibility = View.VISIBLE
            statusTv.text = "Scanning available Bluetooth devices…"
            try {
                val started = adapter.startDiscovery()
                if (!started) {
                    scanSpinner.visibility = View.GONE
                    statusTv.text = "Could not start scan. Tap BT Settings."
                }
            } catch (_: SecurityException) {
                scanSpinner.visibility = View.GONE
                statusTv.text = "Grant Bluetooth Scan permission in Settings."
            }
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            val target = deviceList.getOrNull(position) ?: return@setOnItemClickListener
            performHaptic()
            stopDiscoverySafe()
            if (btController.isConnected()) {
                btController.disconnect()
            }
            if (target.bondState == BluetoothDevice.BOND_BONDED) {
                Toast.makeText(this, "Connecting to ${target.name ?: target.address}…", Toast.LENGTH_SHORT).show()
                mainHandler.postDelayed({ btController.connect(target) }, 250L)
            } else {
                pendingBondConnectAddress = target.address
                Toast.makeText(this, "Pairing with ${target.name ?: target.address}…", Toast.LENGTH_SHORT).show()
                try {
                    val started = target.createBond()
                    if (!started) {
                        pendingBondConnectAddress = null
                        Toast.makeText(this, "Opening Bluetooth Settings to finish pairing…", Toast.LENGTH_SHORT).show()
                        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    }
                } catch (_: SecurityException) {
                    pendingBondConnectAddress = null
                    Toast.makeText(this, R.string.toast_bt_permission_denied, Toast.LENGTH_SHORT).show()
                }
            }
            dialogRef?.dismiss()
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            val target = deviceList.getOrNull(position) ?: return@setOnItemLongClickListener false
            performHaptic()
            val displayName = target.name?.takeIf { it.isNotBlank() } ?: target.address
            AlertDialog.Builder(this)
                .setTitle("Remove Device")
                .setMessage("Remove \"$displayName\" from Bluetooth devices?")
                .setPositiveButton("Remove") { _, _ ->
                    if (btController.isConnected() && btController.getConnectedDeviceName() == displayName) {
                        btController.disconnect()
                    }
                    if (target.bondState == BluetoothDevice.BOND_BONDED) {
                        try {
                            val removeBondMethod = target.javaClass.getMethod("removeBond")
                            removeBondMethod.invoke(target)
                        } catch (_: Exception) {
                            Toast.makeText(this, "Open BT Settings to unpair $displayName", Toast.LENGTH_SHORT).show()
                        }
                    }
                    seenAddresses.remove(target.address)
                    deviceList.removeAt(position)
                    labelList.removeAt(position)
                    listAdapter.notifyDataSetChanged()
                    Toast.makeText(this, "Removed $displayName", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
            true
        }

        val isLight = currentTheme == AppTheme.LIGHT
        val btnPrimaryBg = ContextCompat.getColor(
            this,
            if (isLight) R.color.text_on_light_primary else R.color.surface_dark_elevated
        )
        val btnPrimaryText = ContextCompat.getColor(this, R.color.white)
        val btnSecondaryBg = ContextCompat.getColor(
            this,
            if (isLight) R.color.surface_light_subtle else R.color.surface_dark
        )
        val btnSecondaryText = ContextCompat.getColor(
            this,
            if (isLight) R.color.text_on_light_primary else R.color.text_primary
        )

        fun styleDialogPill(button: AppCompatButton, primary: Boolean) {
            button.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = density * 12f
                setColor(if (primary) btnPrimaryBg else btnSecondaryBg)
            }
            button.setTextColor(if (primary) btnPrimaryText else btnSecondaryText)
            button.alpha = 1f
            button.isAllCaps = false
            button.stateListAnimator = null
            button.minimumHeight = (density * 44f).roundToInt()
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (density * 10f).roundToInt()
            }
        }
        val btnRescan = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (density * 44f).roundToInt(), 1f).apply {
                marginEnd = (density * 6f).roundToInt()
            }
            text = "Rescan"
            styleDialogPill(this, primary = false)
            setOnClickListener {
                performHaptic()
                startDiscoverySafe()
            }
        }
        val btnDisconnectNow = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (density * 44f).roundToInt(), 1f).apply {
                marginStart = (density * 6f).roundToInt()
            }
            text = "Disconnect"
            styleDialogPill(this, primary = false)
            visibility = if (btController.isConnected()) View.VISIBLE else View.GONE
            setOnClickListener {
                performHaptic()
                btController.disconnect()
                statusTv.text = "Disconnected. Tap a device or Rescan."
                visibility = View.GONE
            }
        }
        btnRow.addView(btnRescan)
        btnRow.addView(btnDisconnectNow)
        container.addView(btnRow)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (density * 8f).roundToInt()
            }
        }
        val btnDiscoverable = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (density * 44f).roundToInt(), 1.2f).apply {
                marginEnd = (density * 6f).roundToInt()
            }
            text = "Make Discoverable"
            styleDialogPill(this, primary = true)
            setOnClickListener {
                performHaptic()
                stopDiscoverySafe()
                dialogRef?.dismiss()
                val discoverIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                    putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
                }
                startActivity(discoverIntent)
            }
        }
        val btnBtSettings = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, (density * 44f).roundToInt(), 1f).apply {
                marginStart = (density * 6f).roundToInt()
            }
            text = "BT Settings"
            styleDialogPill(this, primary = false)
            setOnClickListener {
                performHaptic()
                stopDiscoverySafe()
                dialogRef?.dismiss()
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        actionRow.addView(btnDiscoverable)
        actionRow.addView(btnBtSettings)
        container.addView(actionRow)

        val btnClose = AppCompatButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (density * 42f).roundToInt()
            ).apply {
                topMargin = (density * 8f).roundToInt()
                bottomMargin = (density * 14f).roundToInt()
            }
            text = "Cancel"
            styleDialogPill(this, primary = false)
            setOnClickListener {
                performHaptic()
                dialogRef?.dismiss()
            }
        }
        container.addView(btnClose)

        val filter = android.content.IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(discoveryReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(discoveryReceiver, filter)
            }
            receiverRegistered = true
        } catch (_: Exception) {
        }

        dialogRef = AlertDialog.Builder(this)
            .setTitle("Select Bluetooth Device")
            .setView(container)
            .setOnDismissListener {
                stopDiscoverySafe()
                if (receiverRegistered) {
                    try {
                        unregisterReceiver(discoveryReceiver)
                    } catch (_: Exception) {
                    }
                    receiverRegistered = false
                }
            }
            .show()

        startDiscoverySafe()
    }

    override fun onStateChanged(state: BluetoothHidController.ConnectionState, deviceName: String?) {
        btState = state
        btDeviceName = deviceName
        if (state == BluetoothHidController.ConnectionState.CONNECTED && !deviceName.isNullOrBlank()) {
            val idx = savedDevices.indexOfFirst { it.id == activeDeviceId }
            if (idx >= 0 && isPlaceholderDeviceName(savedDevices[idx].name)) {
                savedDevices[idx] = savedDevices[idx].copy(
                    name = deviceName,
                    mode = ControlMode.BT
                )
                saveDevicesToPrefs()
                renderSavedDevices()
            }
        }
        updateStatusUi()
    }

    override fun onError(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun updateStatusUi() {
        val activeDevice = getActiveDevice()
        tvActiveDeviceName.text = "${activeDevice.name}  ▾"

        val dotColor: Int
        val statusText: String

        if (currentMode == ControlMode.IR) {
            if (hasIrEmitter) {
                dotColor = ContextCompat.getColor(this, R.color.status_green)
                statusText = getString(R.string.status_ir_ready)
            } else {
                dotColor = ContextCompat.getColor(this, R.color.status_gray)
                statusText = getString(R.string.status_ir_unavailable)
            }
        } else {
            when (btState) {
                BluetoothHidController.ConnectionState.CONNECTED -> {
                    dotColor = ContextCompat.getColor(this, R.color.status_green)
                    statusText = getString(R.string.status_bt_connected, btDeviceName ?: activeDevice.name)
                }
                BluetoothHidController.ConnectionState.CONNECTING -> {
                    dotColor = ContextCompat.getColor(this, R.color.status_amber)
                    statusText = getString(R.string.status_bt_connecting)
                }
                BluetoothHidController.ConnectionState.REGISTERED -> {
                    dotColor = ContextCompat.getColor(this, R.color.status_amber)
                    statusText = getString(R.string.status_bt_ready)
                }
                BluetoothHidController.ConnectionState.PERMISSION_REQUIRED -> {
                    dotColor = ContextCompat.getColor(this, R.color.status_amber)
                    statusText = getString(R.string.status_bt_permission_needed)
                }
                BluetoothHidController.ConnectionState.DISCONNECTED,
                BluetoothHidController.ConnectionState.UNAVAILABLE -> {
                    dotColor = ContextCompat.getColor(this, R.color.status_gray)
                    statusText = getString(R.string.status_bt_disconnected)
                }
            }
        }

        tvSettingsConnectionStatus.text = statusText
        (statusDot.background as? GradientDrawable)?.setColor(dotColor)
            ?: statusDot.setBackgroundColor(dotColor)
    }

    @Suppress("DEPRECATION")
    private fun performHaptic() {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        if (vibrator == null || !vibrator.hasVibrator()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(
                VibrationEffect.createOneShot(HAPTIC_DURATION_MS, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } else {
            vibrator.vibrate(HAPTIC_DURATION_MS)
        }
    }
}
