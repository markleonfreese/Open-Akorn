package com.openakorn.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.text.InputType
import android.widget.TextView
import android.widget.Toast
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import java.net.SocketTimeoutException
import java.text.DecimalFormatSymbols
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val store = TelemetryStore()
    private val sessionGate = TransportSessionGate()
    private val probeTargetAlertTracker = ProbeTargetAlertTracker()
    private val pitTargetAlertTracker = PitTargetAlertTracker()
    private val chamberDriftAlertTracker = ChamberDriftAlertTracker()
    private val localPreferences by lazy { getSharedPreferences("open_akorn_local", MODE_PRIVATE) }
    private val grillProfiles by lazy {
        LocalGrillProfiles(localPreferences)
    }
    private val lastConnection by lazy { LastConnectionPreferences(localPreferences) }
    private val displayUnits by lazy { DisplayUnitPreferences(localPreferences) }
    private var displayConnectionKey = "display_unit_demo"
    private val cookSessions by lazy {
        val preferences = getSharedPreferences("open_akorn_sessions", MODE_PRIVATE)
        CookSessionHistory(
            persist = { value -> preferences.edit().putString("history_v1", value).apply() },
            encoded = preferences.getString("history_v1", null),
        )
    }
    private val serviceUuid = UUID.fromString(AkornProtocol.STATUS_SERVICE_UUID)
    private val statusUuid = UUID.fromString(AkornProtocol.STATUS_CHARACTERISTIC_UUID)
    private val cccdUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private lateinit var statusText: TextView
    private lateinit var detailText: TextView
    private lateinit var pitCurrent: TextView
    private lateinit var pitTarget: TextView
    private lateinit var probe1Current: TextView
    private lateinit var probe1Target: TextView
    private lateinit var probe2Current: TextView
    private lateinit var probe2Target: TextView
    private lateinit var fanStatusText: TextView
    private lateinit var alarmStatusText: TextView
    private lateinit var controllerMessageStatusText: TextView
    private lateinit var controllerMessageHelpText: TextView
    private lateinit var controllerTimerStatusText: TextView
    private lateinit var nativeUnitText: TextView
    private lateinit var cookTimerText: TextView
    private lateinit var temperatureGraph: TemperatureGraphView
    private lateinit var openLidSimulationCard: View
    private lateinit var openLidSimulationStatus: TextView
    private lateinit var openLidRunSimulationButton: Button
    private lateinit var openLidUnknownAckButton: Button
    private lateinit var openLidOperatorOverrideButton: Button
    private lateinit var openLidLinkLossButton: Button
    private val openLidSimulation = OpenLidModeSimulation()
    private var openLidCycleRunnable: Runnable? = null
    private var openLidCycleTemperatures: List<Double> = emptyList()
    private var openLidCycleAcknowledged = true
    private var openLidSimulationGeneration = 0
    private var demoBaselineReading: TelemetryReading? = null
    private val cookTimer = LocalCookTimer()
    private val temperatureHistory = TemperatureHistory()
    private var timerFinishAnnounced = false
    private var timerNotificationScheduled = false
    private var probeTargetAlertsEnabled = false
    private var requestProbeTargetAlertsAfterPermission = false
    private var pitTargetAlertsEnabled = false
    private var requestPitTargetAlertsAfterPermission = false
    private var requestChamberAlertsAfterPermission = false
    private var requestChamberTestAfterPermission = false
    private var chamberAlertsEnabled = false
    private var chamberAlertConfig = ChamberAlertConfig()
    private lateinit var probeTargetAlertsButton: Button
    private lateinit var pitTargetAlertsButton: Button
    private lateinit var ipInput: EditText
    private lateinit var bleNameInput: EditText

    @Volatile private var tcpMonitor: TcpMonitor? = null
    @Volatile private var bleGatt: BluetoothGatt? = null
    @Volatile private var bleSession = 0L
    private val bleFrameAssemblers = ConcurrentHashMap<BluetoothGatt, BleStatusFrameAssembler>()
    private var tcpStop = AtomicBoolean(true)
    private var bleScanner: BluetoothLeScanner? = null
    private var bleScanCallback: ScanCallback? = null
    private var bleScanTimeout: Runnable? = null
    private var pendingBleName: String? = null
    private var pendingBleDiscovery = false
    private var bleConnectionAttempts = 0
    private var bleAutoReconnectAttempts = 0
    private var bleAutoReconnectRunnable: Runnable? = null
    private var lastConnectionTransport: GrillProfileTransport? = null
    private var reconnectWhenForeground = false
    private var activityInForeground = false
    private var monitoringServiceStarted = false
    private var resumeReadOnlySessionOnStart = false
    private var demoReading: TelemetryReading? = null
    private var pendingCookSessionCsv: String? = null
    @Volatile private var activeSource = "none"

    private val renderTick = object : Runnable {
        override fun run() {
            render()
            val staleBle = BleReconnectPolicy.shouldReconnectForStaleStatus(
                source = activeSource,
                state = store.snapshot(SystemClock.elapsedRealtime()).state,
                hasGatt = bleGatt != null,
                monitoringServiceStarted = monitoringServiceStarted,
            )
            if (staleBle) {
                bleGatt?.let {
                    failGatt(
                        it,
                        "Bluetooth status stopped updating.",
                        retryable = true,
                        errorCode = "ble-status-stale",
                    )
                }
            }
            handler.postDelayed(this, if (activityInForeground) 1_000L else BACKGROUND_RENDER_INTERVAL_MS)
        }
    }

    private val demoTick = object : Runnable {
        override fun run() {
            demoReading?.let {
                store.publish(it, source = "demo", demo = true, nowMillis = SystemClock.elapsedRealtime())
                render()
                handler.postDelayed(this, 1_000L)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failGatt(gatt, "Bluetooth connection ended.", retryable = true)
                return
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                handler.post {
                    if (isCurrentGatt(gatt)) showDetail("Bluetooth connected; checking the read-only status service…")
                }
                val requested = try {
                    gatt.requestMtu(64)
                } catch (_: SecurityException) {
                    false
                }
                if (!requested) {
                    failGatt(gatt, "Could not request a large enough Bluetooth status packet. Try Wi-Fi TCP.")
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post {
                    if (bleGatt === gatt) {
                        bleGatt = null
                        store.disconnect("ble", demo = false)
                        closeGatt(gatt)
                        scheduleBleReconnect("Bluetooth disconnected.")
                    }
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS || mtu < AkornProtocol.MIN_BLE_MTU) {
                failGatt(gatt, "The controller did not negotiate the packet size needed for status updates.")
                return
            }
            if (!hasBlePermissions()) {
                failGatt(gatt, "Bluetooth permission was revoked.")
                return
            }
            try {
                if (!gatt.discoverServices()) {
                    failGatt(gatt, "Could not inspect the Bluetooth status service.")
                }
            } catch (_: SecurityException) {
                failGatt(gatt, "Bluetooth permission was revoked.")
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failGatt(gatt, "Could not inspect the Bluetooth status service.")
                return
            }
            if (!hasBlePermissions()) {
                failGatt(gatt, "Bluetooth permission was revoked.")
                return
            }
            try {
                val service = gatt.getService(serviceUuid)
                val characteristic = service?.getCharacteristic(statusUuid)
                val descriptor = characteristic?.getDescriptor(cccdUuid)
                val subscriptionMode = characteristic?.let {
                    BleStatusSubscription.modeFor(it.properties)
                }
                if (characteristic == null || descriptor == null || subscriptionMode == null) {
                    failGatt(gatt, "The expected read-only AKORN status characteristic was not found.")
                    return
                }
                if (!gatt.setCharacteristicNotification(characteristic, true)) {
                    failGatt(gatt, "Could not subscribe to the AKORN status notification.")
                    return
                }
                val accepted = if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(descriptor, BleStatusSubscription.descriptorValue(subscriptionMode)) ==
                        BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BleStatusSubscription.descriptorValue(subscriptionMode)
                    @Suppress("DEPRECATION")
                    gatt.writeDescriptor(descriptor)
                }
                if (!accepted) failGatt(gatt, "Could not enable read-only status updates.")
            } catch (_: SecurityException) {
                failGatt(gatt, "Bluetooth permission was revoked.")
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (descriptor.uuid == cccdUuid && status != BluetoothGatt.GATT_SUCCESS) {
                failGatt(gatt, "Could not enable read-only status updates.")
            } else if (descriptor.uuid == cccdUuid) {
                handler.post {
                    if (isCurrentGatt(gatt)) showDetail("Subscribed to status only. Waiting for a fresh reading…")
                }
            }
        }

        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleNotification(gatt, characteristic.value ?: return)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleNotification(gatt, value)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        bindViews()
        val previousConnection = lastConnection.load()
        previousConnection?.let { previous ->
            lastConnectionTransport = previous.transport
            when (previous.transport) {
                GrillProfileTransport.WIFI_TCP -> ipInput.setText(previous.endpoint)
                GrillProfileTransport.BLUETOOTH -> bleNameInput.setText(previous.endpoint)
            }
        }
        resumeReadOnlySessionOnStart = ReadOnlyResumePolicy.shouldResume(
            resumeIntent = localPreferences.getBoolean(RESUME_READ_ONLY_SESSION_KEY, false),
            connection = previousConnection,
            savedProcessId = savedInstanceState?.getString(PROCESS_INSTANCE_STATE_KEY),
            currentProcessId = PROCESS_INSTANCE_ID,
            savedBootCount = localPreferences.getInt(RESUME_BOOT_COUNT_KEY, -1).takeIf { it >= 0 },
            currentBootCount = currentBootCount(),
            savedActivitySession = savedInstanceState?.getBoolean(ACTIVITY_SESSION_STATE_KEY) == true,
        )
        probeTargetAlertsEnabled = localPreferences.getBoolean("probe_target_alerts_v1", false)
        pitTargetAlertsEnabled = localPreferences.getBoolean("pit_target_alerts_v1", false)
        probeTargetAlertsButton.setOnClickListener { toggleProbeTargetAlerts() }
        pitTargetAlertsButton.setOnClickListener { togglePitTargetAlerts() }
        chamberAlertsEnabled = localPreferences.getBoolean("chamber_alerts_enabled_v1", false) && LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED
        chamberAlertConfig = loadChamberAlertConfig()
        findViewById<Button>(R.id.chamberAlertsButton).setOnClickListener { promptChamberAlertConfig() }
        findViewById<Button>(R.id.testChamberAlertButton).setOnClickListener { sendChamberAlertTest() }
        findViewById<Button>(R.id.demoButton).setOnClickListener { startDemo() }
        findViewById<Button>(R.id.demoSettingsButton).setOnClickListener { promptDemoScenario() }
        openLidRunSimulationButton.setOnClickListener { startOpenLidDemoCycle(acknowledged = true) }
        openLidUnknownAckButton.setOnClickListener { startOpenLidDemoCycle(acknowledged = false) }
        openLidOperatorOverrideButton.setOnClickListener { simulateOpenLidOperatorOverride() }
        openLidLinkLossButton.setOnClickListener { simulateOpenLidLinkLoss() }
        findViewById<Button>(R.id.openLidResetButton).setOnClickListener { resetOpenLidDemo() }
        findViewById<Button>(R.id.disconnectButton).setOnClickListener { stopCurrentTransport("Disconnected.") }
        findViewById<Button>(R.id.exportDiagnosticsButton).setOnClickListener { shareSanitisedDiagnostics() }
        findViewById<Button>(R.id.quickReconnectButton).setOnClickListener {
            reconnectSelectedTransport()
        }
        findViewById<Button>(R.id.tcpButton).setOnClickListener { startTcpFromInput() }
        findViewById<Button>(R.id.bleButton).setOnClickListener { startBleFromInput() }
        findViewById<Button>(R.id.bleDiscoverButton).setOnClickListener { requestBleDiscovery() }
        findViewById<Button>(R.id.savedGrillsButton).setOnClickListener { showSavedGrills() }
        findViewById<Button>(R.id.displayUnitButton).setOnClickListener { chooseDisplayUnit() }
        findViewById<Button>(R.id.saveWifiProfileButton).setOnClickListener {
            saveCurrentProfile(GrillProfileTransport.WIFI_TCP)
        }
        findViewById<Button>(R.id.saveBluetoothProfileButton).setOnClickListener {
            saveCurrentProfile(GrillProfileTransport.BLUETOOTH)
        }
        findViewById<Button>(R.id.startCookTimerButton).setOnClickListener { promptCookTimer() }
        findViewById<Button>(R.id.cookSessionsButton).setOnClickListener { showCookSessions() }
        findViewById<Button>(R.id.cancelCookTimerButton).setOnClickListener {
            cookTimer.cancel()
            CookTimerNotifications.cancel(this)
            timerFinishAnnounced = false
            timerNotificationScheduled = false
            renderCookTimer()
            Toast.makeText(this, R.string.timer_cancelled, Toast.LENGTH_SHORT).show()
        }
        render()
    }

    override fun onStart() {
        super.onStart()
        activityInForeground = true
        handler.removeCallbacks(renderTick)
        handler.post(renderTick)
        if (reconnectWhenForeground) {
            reconnectWhenForeground = false
            handler.post { reconnectSelectedTransport() }
        } else if (resumeReadOnlySessionOnStart) {
            resumeReadOnlySessionOnStart = false
            showDetail("Restoring the last active read-only grill connection…")
            handler.post {
                if (activeSource == "none") reconnectSelectedTransport()
            }
        }
    }

    override fun onStop() {
        activityInForeground = false
        handler.removeCallbacks(renderTick)
        if (BackgroundMonitoringPolicy.shouldRetainConnection(monitoringServiceStarted, activeSource)) {
            reconnectWhenForeground = false
            showDetail(getString(R.string.background_monitoring_detail))
            handler.postDelayed(renderTick, BACKGROUND_RENDER_INTERVAL_MS)
        } else {
            reconnectWhenForeground = activeSource == "tcp" || activeSource == "ble"
            stopCurrentTransport(
                if (reconnectWhenForeground) "The app paused; reconnecting to the selected grill when it returns."
                else "The app paused and disconnected.",
                preserveReadOnlyResumeIntent = reconnectWhenForeground,
            )
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(PROCESS_INSTANCE_STATE_KEY, PROCESS_INSTANCE_ID)
        outState.putBoolean(
            ACTIVITY_SESSION_STATE_KEY,
            localPreferences.getBoolean(RESUME_READ_ONLY_SESSION_KEY, false) &&
                BackgroundMonitoringPolicy.shouldRetainConnection(monitoringServiceStarted, activeSource),
        )
        super.onSaveInstanceState(outState)
    }

    private fun reconnectSelectedTransport() {
        when (lastConnectionTransport) {
            GrillProfileTransport.WIFI_TCP -> startTcpFromInput()
            GrillProfileTransport.BLUETOOTH -> startBleFromInput()
            null -> Unit
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        val hasActiveSession = activeSource != "none"
        val retainIntent = !isFinishing &&
            BackgroundMonitoringPolicy.shouldRetainConnection(monitoringServiceStarted, activeSource)
        if (hasActiveSession && (isFinishing || retainIntent)) {
            releaseCurrentTransport(preserveReadOnlyResumeIntent = retainIntent)
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CREATE_SESSION_CSV) return
        val csv = pendingCookSessionCsv
        pendingCookSessionCsv = null
        if (resultCode != Activity.RESULT_OK || csv == null) return
        val destination = data?.data ?: run {
            Toast.makeText(this, R.string.session_export_failed, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val output = contentResolver.openOutputStream(destination)
                ?: throw IllegalStateException("No output stream")
            output.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
            Toast.makeText(this, R.string.session_export_saved, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, R.string.session_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        render()
    }

    private fun bindViews() {
        statusText = findViewById(R.id.statusText)
        detailText = findViewById(R.id.detailText)
        pitCurrent = findViewById(R.id.pitCurrent)
        pitTarget = findViewById(R.id.pitTarget)
        probe1Current = findViewById(R.id.probe1Current)
        probe1Target = findViewById(R.id.probe1Target)
        probe2Current = findViewById(R.id.probe2Current)
        probe2Target = findViewById(R.id.probe2Target)
        fanStatusText = findViewById(R.id.fanStatusText)
        alarmStatusText = findViewById(R.id.alarmStatusText)
        controllerMessageStatusText = findViewById(R.id.controllerMessageStatusText)
        controllerMessageHelpText = findViewById(R.id.controllerMessageHelpText)
        controllerTimerStatusText = findViewById(R.id.controllerTimerStatusText)
        nativeUnitText = findViewById(R.id.nativeUnitText)
        cookTimerText = findViewById(R.id.cookTimerText)
        openLidSimulationCard = findViewById(R.id.openLidSimulationCard)
        openLidSimulationStatus = findViewById(R.id.openLidSimulationStatus)
        openLidRunSimulationButton = findViewById(R.id.openLidRunSimulationButton)
        openLidUnknownAckButton = findViewById(R.id.openLidUnknownAckButton)
        openLidOperatorOverrideButton = findViewById(R.id.openLidOperatorOverrideButton)
        openLidLinkLossButton = findViewById(R.id.openLidLinkLossButton)
        probeTargetAlertsButton = findViewById(R.id.probeTargetAlertsButton)
        pitTargetAlertsButton = findViewById(R.id.pitTargetAlertsButton)
        temperatureGraph = findViewById(R.id.temperatureGraph)
        ipInput = findViewById(R.id.ipInput)
        bleNameInput = findViewById(R.id.bleNameInput)
    }

    private fun promptDemoScenario() {
        val fixture = loadDemoFixture()
        if (fixture == null) {
            Toast.makeText(this, R.string.demo_fixture_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        val defaults = DemoScenario.from(fixture)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        fun numberField(labelId: Int, value: Double): EditText {
            val fieldId = View.generateViewId()
            val decimalSeparator = DecimalFormatSymbols.getInstance().decimalSeparator
            val label = TextView(this).apply {
                text = getString(labelId)
                textSize = 14f
                labelFor = fieldId
            }
            form.addView(label, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            return EditText(this).apply {
                id = fieldId
                setText(value.toString().replace('.', decimalSeparator))
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    InputType.TYPE_NUMBER_FLAG_SIGNED
                setSingleLine(true)
                form.addView(this, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        fun optionalIntegerField(labelId: Int, value: Int?): EditText {
            val fieldId = View.generateViewId()
            val label = TextView(this).apply {
                text = getString(labelId)
                textSize = 14f
                labelFor = fieldId
            }
            form.addView(label, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            return EditText(this).apply {
                id = fieldId
                setText(value?.toString().orEmpty())
                inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                form.addView(this, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        fun choiceField(labelId: Int, entries: Array<String>, selectedIndex: Int): Spinner {
            val fieldId = View.generateViewId()
            val label = TextView(this).apply {
                text = getString(labelId)
                textSize = 14f
                labelFor = fieldId
            }
            form.addView(label, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            return Spinner(this).apply {
                id = fieldId
                adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_spinner_item,
                    entries,
                ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                setSelection(selectedIndex)
                form.addView(this, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
        }
        val pit = numberField(R.string.demo_pit_current, defaults.pitC)
        val pitTarget = numberField(R.string.demo_pit_target, defaults.pitTargetC)
        val probe1 = numberField(R.string.demo_probe1_current, defaults.probe1C)
        val probe1Target = numberField(R.string.demo_probe1_target, defaults.probe1TargetC)
        val probe2 = numberField(R.string.demo_probe2_current, defaults.probe2C)
        val probe2Target = numberField(R.string.demo_probe2_target, defaults.probe2TargetC)
        val unitOptions = resources.getStringArray(R.array.demo_unit_options)
        val nativeUnit = choiceField(
            R.string.demo_native_unit,
            unitOptions,
            if (defaults.nativeUnit == "celsius") 1 else 0,
        )
        val fanOptions = resources.getStringArray(R.array.demo_fan_mode_options)
        val fanSelection = when (defaults.fanMode) {
            "off" -> 1
            "auto" -> 2
            "manual" -> 3
            else -> 0
        }
        val fanMode = choiceField(R.string.demo_fan_report, fanOptions, fanSelection)
        val fanPercent = optionalIntegerField(R.string.demo_fan_percent, defaults.fanPercent ?: 5)
        val controllerTimer = optionalIntegerField(
            R.string.demo_controller_timer,
            defaults.controllerTimerMinutes,
        )
        val messageOptions = resources.getStringArray(R.array.demo_controller_message_options)
        val messageSelection = when (defaults.controllerErrorCode) {
            "ErH" -> 1
            "ErP" -> 2
            "ErF" -> 3
            else -> 0
        }
        val controllerMessage = choiceField(
            R.string.demo_controller_message,
            messageOptions,
            messageSelection,
        )
        val stateOptions = resources.getStringArray(R.array.demo_controller_state_options)
        val stateSelection = when (defaults.controllerState) {
            "off" -> 1
            "on" -> 2
            else -> 0
        }
        val controllerState = choiceField(R.string.demo_controller_state, stateOptions, stateSelection)
        val disconnected1 = CheckBox(this).apply {
            text = getString(R.string.demo_probe1_disconnected)
            isChecked = defaults.probe1Disconnected
        }
        val disconnected2 = CheckBox(this).apply {
            text = getString(R.string.demo_probe2_disconnected)
            isChecked = defaults.probe2Disconnected
        }
        val alarm = CheckBox(this).apply {
            text = getString(R.string.demo_alarm_active)
            isChecked = defaults.alarmActive
        }
        val connectionFailure = CheckBox(this).apply {
            text = getString(R.string.demo_connection_failure)
        }
        form.addView(disconnected1)
        form.addView(disconnected2)
        form.addView(alarm)
        form.addView(connectionFailure)
        val help = TextView(this).apply {
            text = getString(R.string.demo_settings_help)
            textSize = 13f
            setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        form.addView(help)
        val scroll = ScrollView(this).apply { addView(form) }

        AlertDialog.Builder(this)
            .setTitle(R.string.demo_settings_title)
            .setView(scroll)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.run_simulation) { _, _ ->
                val temperatures = listOf(pit, pitTarget, probe1, probe1Target, probe2, probe2Target)
                    .map {
                        it.text.toString().trim()
                            .replace(DecimalFormatSymbols.getInstance().decimalSeparator, '.')
                            .toDoubleOrNull()
                    }
                if (temperatures.any { it == null }) {
                    Toast.makeText(this, R.string.demo_invalid_temperature, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val values = temperatures.filterNotNull()
                val simulatedFanMode = when (fanMode.selectedItemPosition) {
                    1 -> "off"
                    2 -> "auto"
                    3 -> "manual"
                    else -> null
                }
                val simulatedFanPercent = if (simulatedFanMode == "manual") {
                    fanPercent.text.toString().trim().toIntOrNull()?.takeIf { it in 1..100 }
                } else null
                val simulatedTimer = controllerTimer.text.toString().trim()
                    .takeIf { it.isNotEmpty() }?.toIntOrNull()
                if ((simulatedFanMode == "manual" && simulatedFanPercent == null) ||
                    (controllerTimer.text.toString().trim().isNotEmpty() &&
                        (simulatedTimer == null || simulatedTimer !in 0..1440))) {
                    Toast.makeText(this, R.string.demo_invalid_report, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                try {
                    startDemo(
                        DemoScenario(
                            pitC = values[0],
                            pitTargetC = values[1],
                            probe1C = values[2],
                            probe1TargetC = values[3],
                            probe2C = values[4],
                            probe2TargetC = values[5],
                            probe1Disconnected = disconnected1.isChecked,
                            probe2Disconnected = disconnected2.isChecked,
                            alarmActive = alarm.isChecked,
                            nativeUnit = if (nativeUnit.selectedItemPosition == 1) "celsius" else "fahrenheit",
                            fanMode = simulatedFanMode,
                            fanPercent = simulatedFanPercent,
                            controllerTimerMinutes = simulatedTimer,
                            controllerErrorCode = when (controllerMessage.selectedItemPosition) {
                                1 -> "ErH"
                                2 -> "ErP"
                                3 -> "ErF"
                                else -> null
                            },
                            controllerState = when (controllerState.selectedItemPosition) {
                                1 -> "off"
                                2 -> "on"
                                else -> null
                            },
                        ),
                        connectionFailure = connectionFailure.isChecked,
                    )
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(this, R.string.demo_invalid_temperature, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun loadDemoFixture(): TelemetryReading? = try {
        assets.open("status.csv").bufferedReader().useLines(DemoFixtureLoader::loadDefaultTcp)
    } catch (_: Exception) {
        null
    }

    private fun startDemo(scenario: DemoScenario? = null, connectionFailure: Boolean = false) {
        clearReadOnlyResumeIntent()
        displayConnectionKey = "display_unit_demo"
        stopMonitoringService()
        stopTransportOnly()
        temperatureHistory.clear()
        activeSource = "demo"
        store.connecting("demo", demo = true)
        val fixture = loadDemoFixture()
        if (fixture == null) {
            store.unavailable()
            showDetail(getString(R.string.demo_fixture_unavailable))
            render()
            return
        }
        demoReading = scenario?.applyTo(fixture) ?: fixture
        if (connectionFailure) {
            demoReading = null
            demoBaselineReading = null
            store.disconnect("demo", demo = true)
            showDetail(getString(R.string.demo_connection_failed))
            render()
            return
        }
        demoBaselineReading = demoReading
        handler.removeCallbacks(demoTick)
        handler.post(demoTick)
        showDetail("SIMULATION — shared protocol fixture; no grill is connected.")
        render()
    }

    private fun startOpenLidDemoCycle(acknowledged: Boolean) {
        if (activeSource != "demo") return
        cancelOpenLidDemoSequence(resetState = true)
        val baseline = demoReading ?: run {
            openLidSimulationStatus.setText(R.string.open_lid_unknown_status)
            renderOpenLidSimulationControls()
            return
        }
        val startingTemperature = baseline.pit.currentC ?: run {
            openLidSimulationStatus.setText(R.string.open_lid_unknown_status)
            renderOpenLidSimulationControls()
            return
        }
        val state = openLidSimulation.begin(
            previousFanMode = baseline.fanMode,
            previousFanPercent = baseline.fanPercent,
            profileKey = "demo",
            unit = baseline.nativeUnit,
            targetC = baseline.pit.targetC,
            alarmActive = baseline.alarm == true,
        )
        if (state != OpenLidSimulationState.WATCHING) {
            renderOpenLidSimulationStatus()
            renderOpenLidSimulationControls()
            return
        }

        openLidCycleAcknowledged = acknowledged
        openLidCycleTemperatures = listOf(
            startingTemperature,
            startingTemperature - 1.0,
            startingTemperature - 2.0,
            startingTemperature - 3.0,
            startingTemperature - 4.0,
            startingTemperature - 3.0,
            startingTemperature - 2.0,
            startingTemperature - 1.0,
        )
        openLidSimulationStatus.text = getString(
            R.string.open_lid_watch_status,
            getString(R.string.fan_auto_reported),
        )
        renderOpenLidSimulationControls()
        playOpenLidDemoSample(0)
    }

    private fun playOpenLidDemoSample(index: Int) {
        if (activeSource != "demo" || index !in openLidCycleTemperatures.indices) return
        val current = demoReading ?: return
        val pitC = openLidCycleTemperatures[index]
        val simulated = DemoScenario.from(current).copy(pitC = pitC).applyTo(current)
        demoReading = simulated
        store.publish(simulated, "demo", demo = true, nowMillis = SystemClock.elapsedRealtime())
        when (openLidSimulation.observe(
            OpenLidSimulationSample(
                elapsedMillis = SystemClock.elapsedRealtime(),
                pitC = pitC,
                profileKey = "demo",
                unit = simulated.nativeUnit,
                targetC = simulated.pit.targetC,
                fresh = true,
                connected = true,
                alarmActive = simulated.alarm == true,
            ),
        )) {
            OpenLidSimulationState.POSSIBLE_OPEN -> {
                openLidSimulation.requestSimulatedPause()
                renderOpenLidSimulationStatus()
                val generation = openLidSimulationGeneration
                handler.postDelayed({
                    if (generation == openLidSimulationGeneration && activeSource == "demo" &&
                        openLidSimulation.state == OpenLidSimulationState.PAUSE_REQUESTED
                    ) {
                        openLidSimulation.reportSimulatedPause(openLidCycleAcknowledged)
                        renderOpenLidSimulationStatus()
                        renderOpenLidSimulationControls()
                    }
                }, OPEN_LID_DEMO_ACK_DELAY_MILLIS)
            }
            else -> Unit
        }
        renderOpenLidSimulationStatus()
        renderOpenLidSimulationControls()
        render()

        if (index + 1 < openLidCycleTemperatures.size && activeSource == "demo" && demoReading != null) {
            val next = Runnable { playOpenLidDemoSample(index + 1) }
            openLidCycleRunnable = next
            handler.postDelayed(next, OPEN_LID_DEMO_SAMPLE_INTERVAL_MILLIS)
        } else {
            openLidCycleRunnable = null
        }
    }

    private fun simulateOpenLidOperatorOverride() {
        if (activeSource != "demo" || openLidSimulation.operatorOverride() != OpenLidSimulationState.OVERRIDDEN) return
        demoReading?.let { current ->
            demoReading = DemoScenario.from(current).copy(fanMode = "manual", fanPercent = 25).applyTo(current)
            store.publish(demoReading!!, "demo", demo = true, nowMillis = SystemClock.elapsedRealtime())
        }
        renderOpenLidSimulationStatus()
        renderOpenLidSimulationControls()
        render()
    }

    private fun simulateOpenLidLinkLoss() {
        if (activeSource != "demo") return
        openLidSimulation.loseConnection()
        cancelOpenLidDemoSequence(resetState = false)
        handler.removeCallbacks(demoTick)
        demoReading = null
        store.disconnect("demo", demo = true)
        showDetail(getString(R.string.demo_connection_failed))
        renderOpenLidSimulationStatus()
        renderOpenLidSimulationControls()
        render()
    }

    private fun resetOpenLidDemo() {
        cancelOpenLidDemoSequence(resetState = true)
        demoReading = demoBaselineReading
        if (activeSource == "demo" && demoReading != null) {
            store.publish(demoReading!!, "demo", demo = true, nowMillis = SystemClock.elapsedRealtime())
            handler.removeCallbacks(demoTick)
            handler.post(demoTick)
        }
        openLidSimulationStatus.setText(R.string.open_lid_reset_status)
        renderOpenLidSimulationControls()
        render()
    }

    private fun cancelOpenLidDemoSequence(resetState: Boolean) {
        openLidSimulationGeneration += 1
        openLidCycleRunnable?.let(handler::removeCallbacks)
        openLidCycleRunnable = null
        openLidCycleTemperatures = emptyList()
        if (resetState) openLidSimulation.reset()
    }

    private fun renderOpenLidSimulationStatus() {
        openLidSimulationStatus.setText(
            when (openLidSimulation.state) {
                OpenLidSimulationState.IDLE -> R.string.open_lid_simulation_idle
                OpenLidSimulationState.WATCHING -> R.string.open_lid_watch_status
                OpenLidSimulationState.POSSIBLE_OPEN, OpenLidSimulationState.PAUSE_REQUESTED ->
                    R.string.open_lid_possible_open
                OpenLidSimulationState.PAUSE_CONFIRMED -> R.string.open_lid_pause_confirmed
                OpenLidSimulationState.PAUSE_UNKNOWN -> R.string.open_lid_pause_unknown
                OpenLidSimulationState.RESTORED -> R.string.open_lid_restored
                OpenLidSimulationState.NOT_ELIGIBLE -> R.string.open_lid_not_eligible
                OpenLidSimulationState.UNKNOWN -> R.string.open_lid_unknown_status
                OpenLidSimulationState.OVERRIDDEN -> R.string.open_lid_operator_override_status
                OpenLidSimulationState.LINK_LOST -> R.string.open_lid_link_loss_status
                OpenLidSimulationState.ALARM_ACTIVE -> R.string.open_lid_alarm_status
            },
        )
        if (openLidSimulation.state == OpenLidSimulationState.WATCHING) {
            openLidSimulationStatus.text = getString(
                R.string.open_lid_watch_status,
                getString(R.string.fan_auto_reported),
            )
        } else if (openLidSimulation.state == OpenLidSimulationState.RESTORED) {
            openLidSimulationStatus.text = getString(
                R.string.open_lid_restored,
                openLidSimulation.previousFanMode ?: getString(R.string.unknown),
            )
        }
    }

    private fun renderOpenLidSimulationControls() {
        val state = openLidSimulation.state
        openLidRunSimulationButton.isEnabled = activeSource == "demo" && demoReading != null
        openLidUnknownAckButton.isEnabled = activeSource == "demo" && demoReading != null
        openLidOperatorOverrideButton.isEnabled = state in setOf(
            OpenLidSimulationState.PAUSE_CONFIRMED,
            OpenLidSimulationState.PAUSE_UNKNOWN,
        )
        openLidLinkLossButton.isEnabled = state in setOf(
            OpenLidSimulationState.WATCHING,
            OpenLidSimulationState.POSSIBLE_OPEN,
            OpenLidSimulationState.PAUSE_REQUESTED,
            OpenLidSimulationState.PAUSE_CONFIRMED,
            OpenLidSimulationState.PAUSE_UNKNOWN,
        )
    }

    private fun startTcpFromInput() {
        val rawAddress = ipInput.text.toString().trim()
        val addressBytes = PrivateAddress.parse(rawAddress)
        if (addressBytes == null) {
            Toast.makeText(this, "Enter your grill's private IPv4 address.", Toast.LENGTH_SHORT).show()
            return
        }
        startTcp(addressBytes)
    }

    private fun saveCurrentProfile(transport: GrillProfileTransport) {
        val endpoint = when (transport) {
            GrillProfileTransport.WIFI_TCP -> ipInput.text.toString().trim()
            GrillProfileTransport.BLUETOOTH -> bleNameInput.text.toString().trim()
        }
        val candidate = GrillProfile("Grill", transport, endpoint)
        if (!candidate.isValid()) {
            Toast.makeText(
                this,
                if (transport == GrillProfileTransport.WIFI_TCP) R.string.invalid_wifi_profile
                else R.string.invalid_bluetooth_profile,
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        val nameInput = EditText(this).apply {
            hint = getString(R.string.grill_profile_name)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            maxLines = 1
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(nameInput)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.save_grill_profile)
            .setView(content)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val profile = candidate.copy(name = nameInput.text.toString().trim())
                if (grillProfiles.add(profile)) {
                    displayUnits.migrateConnectionPreference(transport.protocolKey(), endpoint, profile.id)
                    if (activeSource == transport.protocolKey() && currentEndpoint(transport) == endpoint) {
                        displayConnectionKey = DisplayUnitPreferences.profileKey(profile.id)
                    }
                    Toast.makeText(this, R.string.profile_saved, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, R.string.profile_not_saved, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showSavedGrills() {
        val profiles = grillProfiles.all()
        if (profiles.isEmpty()) {
            Toast.makeText(this, R.string.no_saved_grills, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = profiles.map { profile ->
            val transport = getString(
                if (profile.transport == GrillProfileTransport.WIFI_TCP) R.string.profile_wifi
                else R.string.profile_bluetooth,
            )
            getString(R.string.saved_grill_label, profile.name, transport, profile.endpoint)
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.saved_grills)
            .setItems(labels) { _, index -> loadGrillProfile(profiles[index]) }
            .setPositiveButton(R.string.forget_grill) { _, _ -> showForgetGrill() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showForgetGrill() {
        val profiles = grillProfiles.all()
        if (profiles.isEmpty()) return
        val labels = profiles.map { getString(R.string.saved_grill_forget_label, it.name, it.endpoint) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.forget_grill)
            .setItems(labels) { _, index ->
                if (grillProfiles.remove(profiles[index])) {
                    Toast.makeText(this, R.string.grill_profile_forgotten, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun chooseDisplayUnit() {
        val current = displayUnits.get(displayConnectionKey)
        val units = arrayOf(getString(R.string.celsius), getString(R.string.fahrenheit))
        AlertDialog.Builder(this)
            .setTitle(R.string.choose_display_unit)
            .setSingleChoiceItems(units, if (current == DisplayUnit.CELSIUS) 0 else 1) { dialog, index ->
                displayUnits.set(
                    displayConnectionKey,
                    if (index == 0) DisplayUnit.CELSIUS else DisplayUnit.FAHRENHEIT,
                )
                dialog.dismiss()
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadGrillProfile(profile: GrillProfile) {
        when (profile.transport) {
            GrillProfileTransport.WIFI_TCP -> {
                ipInput.setText(profile.endpoint)
                bleNameInput.text.clear()
            }
            GrillProfileTransport.BLUETOOTH -> {
                bleNameInput.setText(profile.endpoint)
                ipInput.text.clear()
            }
        }
        displayUnits.migrateConnectionPreference(profile.transport.protocolKey(), profile.endpoint, profile.id)
        displayConnectionKey = DisplayUnitPreferences.profileKey(profile.id)
        render()
        showDetail(getString(R.string.profile_loaded, profile.name))
    }

    private fun startTcp(address: ByteArray) {
        stopTransportOnly()
        startMonitoringService()
        lastConnectionTransport = GrillProfileTransport.WIFI_TCP
        lastConnection.save(GrillProfileTransport.WIFI_TCP, ipInput.text.toString())
        displayConnectionKey = displayPreferenceKey(GrillProfileTransport.WIFI_TCP, ipInput.text.toString().trim())
        temperatureHistory.clear()
        activeSource = "tcp"
        val session = sessionGate.start()
        val stop = AtomicBoolean(false)
        tcpStop = stop
        val monitor = TcpMonitor(address)
        tcpMonitor = monitor
        store.connecting("tcp")
        showDetail("Connecting to the selected private address on TCP 3333…")
        render()
        Thread({
            var retryDelaySeconds = 2L
            var attempt = 0
            while (!stop.get()) {
                val retryInSeconds = retryDelaySeconds
                if (attempt > 0) store.noteReconnect()
                attempt += 1
                monitor.run(
                    shouldStop = { stop.get() },
                    onReading = { reading ->
                        handler.post {
                            if (!stop.get() && activeSource == "tcp" && sessionGate.isCurrent(session)) {
                                markReadOnlyResumeIntent()
                                store.publish(reading, "tcp", demo = false, nowMillis = SystemClock.elapsedRealtime())
                                showDetail("Read-only TCP status • frame 20 bytes • local connection")
                                render()
                            }
                        }
                    },
                    onUnavailable = { errorCode ->
                        handler.post {
                            if (stop.get() || activeSource != "tcp" || !sessionGate.isCurrent(session)) return@post
                            if (errorCode in setOf("ambiguous-status-profile", "invalid-status-frame", "truncated-status-frame")) store.reject(errorCode)
                            else store.unavailable(errorCode)
                            showDetail(getString(R.string.tcp_connection_lost_retrying, retryInSeconds))
                            render()
                        }
                    },
                )
                if (stop.get()) break
                handler.post {
                    if (!stop.get() && activeSource == "tcp" && sessionGate.isCurrent(session)) {
                        store.connecting("tcp")
                        render()
                    }
                }
                try {
                    Thread.sleep(retryInSeconds * 1_000L)
                } catch (_: InterruptedException) {
                    break
                }
                retryDelaySeconds = (retryDelaySeconds * 2).coerceAtMost(30L)
            }
            if (tcpMonitor === monitor) tcpMonitor = null
        }, "open-akorn-tcp").apply {
            isDaemon = true
            start()
        }
    }

    private fun startBleFromInput() {
        val name = bleNameInput.text.toString().trim()
        if (!LastConnection(GrillProfileTransport.BLUETOOTH, name).isValid()) {
            Toast.makeText(this, "Enter the exact Akorn-* name shown by your controller.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingBleName = name
        if (!hasBlePermissions()) {
            requestPermissions(neededBlePermissions(), BLE_PERMISSION_REQUEST)
            return
        }
        pendingBleName = null
        startBle(name)
    }

    private fun requestBleDiscovery() {
        pendingBleDiscovery = true
        if (!hasBlePermissions()) {
            requestPermissions(neededBlePermissions(), BLE_PERMISSION_REQUEST)
            return
        }
        pendingBleDiscovery = false
        discoverBleDevices()
    }

    private fun discoverBleDevices() {
        stopTransportOnly()
        activeSource = "ble"
        val session = sessionGate.start()
        store.connecting("ble")
        showDetail("Scanning briefly for nearby AKORN devices. Nothing connects until you choose one.")
        render()
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            finishBleDiscovery(session, emptyMap(), "Bluetooth is unavailable or turned off.")
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            finishBleDiscovery(session, emptyMap(), "Bluetooth scanning is unavailable on this device.")
            return
        }
        val found = linkedMapOf<String, BluetoothDevice>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = try {
                    result.device.name
                } catch (_: SecurityException) {
                    null
                }
                if (!AkornProtocol.isAkornDeviceName(name)) return
                handler.post {
                    if (isCurrentSession(session, "ble")) found.putIfAbsent(name!!, result.device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                handler.post {
                    if (isCurrentSession(session, "ble")) {
                        finishBleDiscovery(session, emptyMap(), "Bluetooth scan failed. Check Bluetooth settings and try again.")
                    }
                }
            }
        }
        bleScanner = scanner
        bleScanCallback = callback
        try {
            scanner.startScan(
                null,
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(),
                callback,
            )
            val timeout = Runnable {
                if (!isCurrentSession(session, "ble")) return@Runnable
                finishBleDiscovery(session, found.toMap(), null)
            }
            bleScanTimeout = timeout
            handler.postDelayed(timeout, BLE_DISCOVERY_TIMEOUT_MS)
        } catch (_: SecurityException) {
            finishBleDiscovery(session, emptyMap(), "Bluetooth permission was not granted.")
        } catch (_: Exception) {
            finishBleDiscovery(session, emptyMap(), "Bluetooth scanning could not start.")
        }
    }

    private fun finishBleDiscovery(
        session: Long,
        devices: Map<String, BluetoothDevice>,
        failure: String?,
    ) {
        if (!isCurrentSession(session, "ble")) return
        stopBleScan()
        sessionGate.invalidate()
        activeSource = "none"
        store.disconnect("ble", demo = false)
        if (failure != null) {
            showDetail(failure)
            render()
            return
        }
        if (devices.isEmpty()) {
            showDetail("No nearby AKORN device was found. Check that it is advertising or enter its name manually.")
            render()
            return
        }
        showDetail("${devices.size} AKORN device${if (devices.size == 1) "" else "s"} found. Choose one to connect.")
        render()
        val names = devices.keys.toTypedArray()
        val selectedDevices = devices.values.toList()
        AlertDialog.Builder(this)
            .setTitle("Choose an AKORN device")
            .setItems(names) { _, index ->
                bleNameInput.setText(names[index])
                connectSelectedBleDevice(names[index], selectedDevices[index])
            }
            .setNegativeButton("Cancel") { _, _ ->
                showDetail("No device connected. Choose a device or enter its name manually.")
            }
            .show()
    }

    private fun connectSelectedBleDevice(name: String, device: BluetoothDevice) {
        if (!hasBlePermissions()) {
            pendingBleName = name
            requestPermissions(neededBlePermissions(), BLE_PERMISSION_REQUEST)
            return
        }
        stopTransportOnly()
        bleAutoReconnectAttempts = 0
        lastConnectionTransport = GrillProfileTransport.BLUETOOTH
        lastConnection.save(GrillProfileTransport.BLUETOOTH, name)
        displayConnectionKey = displayPreferenceKey(GrillProfileTransport.BLUETOOTH, name)
        temperatureHistory.clear()
        activeSource = "ble"
        val session = sessionGate.start()
        if (bleConnectionAttempts > 0) store.noteReconnect()
        bleConnectionAttempts += 1
        store.connecting("ble")
        showDetail("Connecting to $name for read-only status. No pairing or provisioning is performed.")
        render()
        connectBle(device, session)
    }

    private fun startBle(name: String, automaticRetry: Boolean = false) {
        stopTransportOnly()
        if (!automaticRetry) bleAutoReconnectAttempts = 0
        lastConnectionTransport = GrillProfileTransport.BLUETOOTH
        lastConnection.save(GrillProfileTransport.BLUETOOTH, name)
        displayConnectionKey = displayPreferenceKey(GrillProfileTransport.BLUETOOTH, name)
        temperatureHistory.clear()
        activeSource = "ble"
        val session = sessionGate.start()
        if (bleConnectionAttempts > 0) store.noteReconnect()
        bleConnectionAttempts += 1
        store.connecting("ble")
        showDetail("Scanning briefly for the exact device name. No pairing or provisioning is performed.")
        render()
        val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            store.disconnect("ble", demo = false)
            showDetail("Bluetooth is unavailable or turned off.")
            render()
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            store.disconnect("ble", demo = false)
            showDetail("Bluetooth scanning is unavailable on this device.")
            render()
            return
        }
        bleScanner = scanner
        val callback = createBleScanCallback(session, name)
        bleScanCallback = callback
        try {
            scanner.startScan(
                null,
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(),
                callback,
            )
            val timeout = Runnable {
                if (!isCurrentSession(session, "ble")) return@Runnable
                stopBleScan()
                if (bleGatt == null) {
                    store.disconnect("ble", demo = false)
                    showDetail("No matching device was found. Check the exact Akorn-* name.")
                    scheduleBleReconnect("No matching Bluetooth device was found.")
                    render()
                }
            }
            bleScanTimeout = timeout
            handler.postDelayed(timeout, BLE_SCAN_TIMEOUT_MS)
        } catch (_: SecurityException) {
            stopBleScan()
            store.disconnect("ble", demo = false)
            showDetail("Bluetooth permission was not granted.")
        } catch (_: Exception) {
            stopBleScan()
            store.disconnect("ble", demo = false)
            showDetail("Bluetooth scanning could not start.")
        }
        render()
    }

    private fun displayPreferenceKey(transport: GrillProfileTransport, endpoint: String): String {
        val trimmedEndpoint = endpoint.trim()
        val savedProfile = DisplayUnitPreferences.savedProfileForConnection(
            transport,
            trimmedEndpoint,
            grillProfiles.all(),
        ) ?: return DisplayUnitPreferences.connectionKey(transport.protocolKey(), trimmedEndpoint)
        displayUnits.migrateConnectionPreference(transport.protocolKey(), trimmedEndpoint, savedProfile.id)
        return DisplayUnitPreferences.profileKey(savedProfile.id)
    }

    private fun currentEndpoint(transport: GrillProfileTransport): String = when (transport) {
        GrillProfileTransport.WIFI_TCP -> ipInput.text.toString().trim()
        GrillProfileTransport.BLUETOOTH -> bleNameInput.text.toString().trim()
    }

    private fun createBleScanCallback(session: Long, wantedName: String): ScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = try {
                result.device.name
            } catch (_: SecurityException) {
                null
            }
            if (name != wantedName) return
            handler.post {
                if (!isCurrentSession(session, "ble") || bleGatt != null) return@post
                stopBleScan()
                connectBle(result.device, session)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            handler.post {
                if (!isCurrentSession(session, "ble")) return@post
                stopBleScan()
                store.disconnect("ble", demo = false)
                showDetail("Bluetooth scan failed. Check permissions and try again.")
                render()
            }
        }
    }

    private fun connectBle(device: BluetoothDevice, session: Long) {
        if (!isCurrentSession(session, "ble")) return
        showDetail("Connecting to the selected Bluetooth device…")
        try {
            startMonitoringService()
            val gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            bleSession = session
            bleGatt = gatt
            handler.postDelayed({
                if (isCurrentSession(session, "ble") && bleGatt === gatt &&
                    store.snapshot(SystemClock.elapsedRealtime()).reading == null
                ) {
                    failGatt(gatt, "Bluetooth did not produce a fresh status reading.", retryable = true)
                }
            }, BLE_CONNECT_TIMEOUT_MS)
        } catch (_: SecurityException) {
            if (isCurrentSession(session, "ble")) {
                stopMonitoringService()
                store.disconnect("ble", demo = false)
                showDetail("Bluetooth permission was revoked.")
                render()
            }
        } catch (_: Exception) {
            if (isCurrentSession(session, "ble")) {
                stopMonitoringService()
                store.disconnect("ble", demo = false)
                showDetail("The selected Bluetooth device could not be opened.")
                render()
            }
        }
    }

    private fun handleNotification(gatt: BluetoothGatt, value: ByteArray) {
        if (!isCurrentGatt(gatt)) return
        val readings = try {
            bleFrameAssemblers.computeIfAbsent(gatt) { BleStatusFrameAssembler() }.accept(value)
        } catch (_: IllegalArgumentException) {
            handler.post {
                if (isCurrentGatt(gatt)) {
                    store.reject("invalid-status-frame")
                    showDetail("An invalid status notification arrived; the previous reading was cleared.")
                    render()
                }
            }
            return
        }
        if (readings.isEmpty()) return
        handler.post {
            if (isCurrentGatt(gatt)) {
                readings.forEach { reading ->
                    markReadOnlyResumeIntent()
                    store.publish(reading, "ble", demo = false, nowMillis = SystemClock.elapsedRealtime())
                }
                bleAutoReconnectAttempts = 0
                cancelBleAutoReconnect()
                showDetail("Read-only Bluetooth status • fresh notification received")
                render()
            }
        }
    }

    private fun failGatt(
        gatt: BluetoothGatt,
        message: String,
        retryable: Boolean = false,
        errorCode: String? = null,
    ) {
        handler.post {
            if (isCurrentGatt(gatt)) {
                bleGatt = null
                if (errorCode != null) store.unavailable(errorCode)
                store.disconnect("ble", demo = false)
                closeGatt(gatt)
                if (retryable) {
                    scheduleBleReconnect(message)
                } else {
                    stopMonitoringService()
                    showDetail(message)
                }
                render()
            }
        }
    }

    private fun scheduleBleReconnect(reason: String) {
        if (activeSource != "ble" || lastConnectionTransport != GrillProfileTransport.BLUETOOTH ||
            !monitoringServiceStarted || bleAutoReconnectRunnable != null
        ) return

        val retryNumber = bleAutoReconnectAttempts + 1
        val delay = BleReconnectPolicy.delayMillis(retryNumber)
        if (delay == null) {
            stopMonitoringService()
            showDetail("$reason Automatic reconnect stopped after ${BleReconnectPolicy.MAX_RETRIES} attempts. Tap Reconnect to try again.")
            render()
            return
        }

        bleAutoReconnectAttempts = retryNumber
        showDetail("$reason Retrying the read-only Bluetooth connection in ${delay / 1_000}s ($retryNumber/${BleReconnectPolicy.MAX_RETRIES}).")
        val reconnect = Runnable {
            bleAutoReconnectRunnable = null
            if (activeSource != "ble" || lastConnectionTransport != GrillProfileTransport.BLUETOOTH ||
                !monitoringServiceStarted || bleGatt != null || bleScanner != null
            ) return@Runnable
            val endpoint = lastConnection.load()?.takeIf {
                it.transport == GrillProfileTransport.BLUETOOTH
            }?.endpoint
            if (endpoint.isNullOrBlank()) {
                stopMonitoringService()
                showDetail("The saved Bluetooth device is unavailable. Tap Reconnect to try again.")
                render()
                return@Runnable
            }
            startBle(endpoint, automaticRetry = true)
        }
        bleAutoReconnectRunnable = reconnect
        handler.postDelayed(reconnect, delay)
        render()
    }

    private fun cancelBleAutoReconnect() {
        bleAutoReconnectRunnable?.let(handler::removeCallbacks)
        bleAutoReconnectRunnable = null
    }

    private fun closeGatt(gatt: BluetoothGatt) {
        bleFrameAssemblers.remove(gatt)?.reset()
        try {
            gatt.disconnect()
        } catch (_: SecurityException) {
            // Permissions can be revoked while an asynchronous GATT callback is pending.
        } catch (_: Exception) {
        }
        try {
            gatt.close()
        } catch (_: SecurityException) {
            // Closing remains best-effort after permission revocation.
        } catch (_: Exception) {
        }
    }

    private fun stopBleScan() {
        bleScanTimeout?.let(handler::removeCallbacks)
        bleScanTimeout = null
        val scanner = bleScanner
        val callback = bleScanCallback
        if (scanner != null && callback != null) {
            try {
                scanner.stopScan(callback)
            } catch (_: SecurityException) {
                // The permission may have been revoked between scan start and stop.
            } catch (_: Exception) {
            }
        }
        bleScanner = null
        bleScanCallback = null
    }

    private fun stopTransportOnly() {
        cancelOpenLidDemoSequence(resetState = true)
        cancelBleAutoReconnect()
        sessionGate.invalidate()
        probeTargetAlertTracker.reset()
        pitTargetAlertTracker.reset()
        handler.removeCallbacks(demoTick)
        demoReading = null
        tcpStop.set(true)
        tcpMonitor?.stop()
        tcpMonitor = null
        stopBleScan()
        val gatt = bleGatt
        bleGatt = null
        bleSession = 0L
        if (gatt != null) closeGatt(gatt)
    }

    private fun isCurrentSession(session: Long, source: String): Boolean =
        activeSource == source && sessionGate.isCurrent(session)

    private fun isCurrentGatt(gatt: BluetoothGatt): Boolean =
        activeSource == "ble" && bleGatt === gatt && sessionGate.isCurrent(bleSession)

    private fun stopCurrentTransport(message: String, preserveReadOnlyResumeIntent: Boolean = false) {
        releaseCurrentTransport(preserveReadOnlyResumeIntent)
        showDetail(message)
        render()
    }

    private fun releaseCurrentTransport(preserveReadOnlyResumeIntent: Boolean) {
        if (!preserveReadOnlyResumeIntent) clearReadOnlyResumeIntent()
        stopTransportOnly()
        bleAutoReconnectAttempts = 0
        stopMonitoringService()
        val previous = activeSource
        activeSource = "none"
        store.disconnect(previous, demo = previous == "demo")
    }

    private fun markReadOnlyResumeIntent() {
        if (!localPreferences.getBoolean(RESUME_READ_ONLY_SESSION_KEY, false)) {
            localPreferences.edit()
                .putBoolean(RESUME_READ_ONLY_SESSION_KEY, true)
                .putInt(RESUME_BOOT_COUNT_KEY, currentBootCount())
                .apply()
        }
    }

    private fun clearReadOnlyResumeIntent() {
        localPreferences.edit()
            .putBoolean(RESUME_READ_ONLY_SESSION_KEY, false)
            .remove(RESUME_BOOT_COUNT_KEY)
            .apply()
        resumeReadOnlySessionOnStart = false
    }

    private fun currentBootCount(): Int = try {
        Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: RuntimeException) {
        -1
    }

    private fun startMonitoringService() {
        val intent = Intent(this, ReadOnlyMonitoringService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
            monitoringServiceStarted = true
        } catch (_: SecurityException) {
            monitoringServiceStarted = false
            showDetail("Background monitoring could not start. The connection will stop when the app is hidden.")
        } catch (_: IllegalStateException) {
            monitoringServiceStarted = false
            showDetail("Background monitoring could not start. The connection will stop when the app is hidden.")
        }
    }

    private fun stopMonitoringService() {
        stopService(Intent(this, ReadOnlyMonitoringService::class.java))
        monitoringServiceStarted = false
    }

    private fun hasBlePermissions(): Boolean = neededBlePermissions().all {
        checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
    }

    private fun neededBlePermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    @Deprecated("Permission callback is retained for API 29+ compatibility")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NOTIFICATION_PERMISSION_REQUEST) {
            val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            if (requestProbeTargetAlertsAfterPermission) {
                requestProbeTargetAlertsAfterPermission = false
                if (granted) setProbeTargetAlertsEnabled(true)
                else Toast.makeText(this, R.string.probe_target_notification_permission_denied, Toast.LENGTH_LONG).show()
            }
            if (requestPitTargetAlertsAfterPermission) {
                requestPitTargetAlertsAfterPermission = false
                if (granted) setPitTargetAlertsEnabled(true)
                else Toast.makeText(this, R.string.pit_target_notification_permission_denied, Toast.LENGTH_LONG).show()
            }
            if (requestChamberAlertsAfterPermission) {
                requestChamberAlertsAfterPermission = false
                if (granted) setChamberAlertsEnabled(true)
                else Toast.makeText(this, R.string.probe_target_notification_permission_denied, Toast.LENGTH_LONG).show()
            }
            if (requestChamberTestAfterPermission) {
                requestChamberTestAfterPermission = false
                if (granted) ChamberDriftNotifications.showTest(this)
                else Toast.makeText(this, R.string.chamber_test_permission_pending, Toast.LENGTH_LONG).show()
            }
            val now = SystemClock.elapsedRealtime()
            val remaining = cookTimer.remainingMillis(now)
            if (granted && remaining != null && remaining > 0L) {
                timerNotificationScheduled = CookTimerNotifications.schedule(this, now + remaining)
            } else if (!granted && remaining != null && remaining > 0L) {
                Toast.makeText(this, R.string.timer_notification_permission_denied, Toast.LENGTH_LONG).show()
            }
            return
        }
        if (requestCode != BLE_PERMISSION_REQUEST) return
        if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            if (pendingBleDiscovery) {
                pendingBleDiscovery = false
                discoverBleDevices()
                return
            }
            val name = pendingBleName
            pendingBleName = null
            name?.let { startBle(it) }
        } else {
            pendingBleDiscovery = false
            pendingBleName = null
            showDetail("Bluetooth permission was denied; no device was scanned.")
            render()
        }
    }

    private fun render() {
        val displayUnit = displayUnits.get(displayConnectionKey)
        findViewById<Button>(R.id.displayUnitButton).setText(
            if (displayUnit == DisplayUnit.CELSIUS) R.string.display_unit_celsius
            else R.string.display_unit_fahrenheit,
        )
        renderCookTimer()
        val snapshot = store.snapshot(SystemClock.elapsedRealtime())
        openLidSimulationCard.visibility = if (snapshot.demo) View.VISIBLE else View.GONE
        renderOpenLidSimulationStatus()
        renderOpenLidSimulationControls()
        findViewById<Button>(R.id.quickReconnectButton).isEnabled =
            lastConnectionTransport != null && snapshot.state !in setOf(LinkState.CONNECTING, LinkState.LIVE)
        renderProbeTargetAlertControl()
        renderPitTargetAlertControl()
        if (snapshot.state == LinkState.LIVE && !snapshot.demo && snapshot.reading != null) {
            if (probeTargetAlertsEnabled) {
                probeTargetAlertTracker.update(snapshot.reading).forEach {
                    ProbeTargetNotifications.showReached(this, it, displayUnit)
                }
            } else {
                probeTargetAlertTracker.breakContinuity()
            }
        } else {
            probeTargetAlertTracker.breakContinuity()
        }
        if (snapshot.state == LinkState.LIVE && !snapshot.demo && snapshot.reading != null &&
            snapshot.source in setOf("tcp", "ble") &&
            pitTargetAlertsEnabled && ProbeTargetNotifications.canPost(this)
        ) {
            pitTargetAlertTracker.update(snapshot.reading)?.let {
                ProbeTargetNotifications.showPitTargetReached(this, it, displayUnit)
            }
        } else {
            pitTargetAlertTracker.breakContinuity()
        }
        if (LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED && chamberAlertsEnabled && ChamberDriftNotifications.canPost(this) &&
            snapshot.state == LinkState.LIVE && !snapshot.demo && snapshot.reading != null &&
            snapshot.source in setOf("tcp", "ble")
        ) {
            chamberDriftAlertTracker.update(
                currentC = snapshot.reading.pit.currentC,
                sampleAtMillis = snapshot.sampleAtMillis,
                nowMillis = SystemClock.elapsedRealtime(),
                config = chamberAlertConfig,
            ).forEach { ChamberDriftNotifications.show(this, it, displayUnit) }
        } else {
            chamberDriftAlertTracker.breakContinuity()
        }
        val now = SystemClock.elapsedRealtime()
        if (snapshot.state == LinkState.LIVE) temperatureHistory.record(snapshot.reading, now)
        else if (snapshot.state == LinkState.DISCONNECTED || snapshot.state == LinkState.STALE) temperatureHistory.record(null, now)
        if (snapshot.state == LinkState.LIVE && !snapshot.demo && snapshot.reading != null) {
            cookSessions.record(snapshot.source, snapshot.reading, System.currentTimeMillis(), demo = snapshot.demo)
        } else {
            cookSessions.finish(System.currentTimeMillis())
        }
        temperatureGraph.submit(temperatureHistory.snapshot())
        val stateLabel = getString(
            when (snapshot.state) {
                LinkState.WAITING -> R.string.state_waiting
                LinkState.CONNECTING -> R.string.state_connecting
                LinkState.LIVE -> R.string.state_live
                LinkState.STALE -> R.string.state_stale
                LinkState.DISCONNECTED -> R.string.state_disconnected
                LinkState.UNAVAILABLE -> R.string.state_unavailable
            },
        )
        val statusFormat = when {
            snapshot.demo -> R.string.status_simulation
            snapshot.source == "none" -> R.string.status_idle
            else -> R.string.status_live_monitor
        }
        statusText.setTextIfChanged(getString(statusFormat, stateLabel))
        val statusColor = resources.getColor(
            if (snapshot.state == LinkState.LIVE) R.color.akorn_green else R.color.akorn_amber,
            theme,
        )
        if (statusText.currentTextColor != statusColor) statusText.setTextColor(statusColor)
        val reading = snapshot.reading
        if (reading == null) {
            val unavailable = getString(R.string.temperature_missing, displayUnit.suffix)
            val targetUnavailable = getString(R.string.target_unavailable)
            val unknown = getString(R.string.unknown)
            pitCurrent.setTextIfChanged(unavailable)
            pitTarget.setTextIfChanged(targetUnavailable)
            probe1Current.setTextIfChanged(unavailable)
            probe1Target.setTextIfChanged(targetUnavailable)
            probe2Current.setTextIfChanged(unavailable)
            probe2Target.setTextIfChanged(targetUnavailable)
            fanStatusText.setTextIfChanged(unknown)
            alarmStatusText.setTextIfChanged(unknown)
            controllerMessageStatusText.setTextIfChanged(getString(R.string.controller_message_not_reported))
            controllerMessageHelpText.text = ""
            controllerMessageHelpText.visibility = View.GONE
            controllerTimerStatusText.setTextIfChanged(getString(R.string.controller_timer_unknown))
            nativeUnitText.setTextIfChanged(getString(R.string.native_unit_unknown))
            if (alarmStatusText.currentTextColor != getColor(R.color.akorn_ink)) {
                alarmStatusText.setTextColor(getColor(R.color.akorn_ink))
            }
            return
        }
        pitCurrent.setTextIfChanged(displayTemperature(
            probe = reading.pit,
            target = false,
            nativeUnit = reading.nativeUnit,
            unit = displayUnit,
        ))
        pitTarget.setTextIfChanged(getString(
            R.string.target_value,
            displayTemperature(
                probe = reading.pit,
                target = true,
                nativeUnit = reading.nativeUnit,
                unit = displayUnit,
            ),
        ))
        probe1Current.setTextIfChanged(displayTemperature(
            probe = reading.probe1,
            target = false,
            nativeUnit = reading.nativeUnit,
            unit = displayUnit,
        ))
        probe1Target.setTextIfChanged(getString(
            R.string.target_value,
            displayTemperature(
                probe = reading.probe1,
                target = true,
                nativeUnit = reading.nativeUnit,
                unit = displayUnit,
            ),
        ))
        probe2Current.setTextIfChanged(displayTemperature(
            probe = reading.probe2,
            target = false,
            nativeUnit = reading.nativeUnit,
            unit = displayUnit,
        ))
        probe2Target.setTextIfChanged(getString(
            R.string.target_value,
            displayTemperature(
                probe = reading.probe2,
                target = true,
                nativeUnit = reading.nativeUnit,
                unit = displayUnit,
            ),
        ))
        val unitLabel = when (reading.nativeUnit) {
            "celsius" -> getString(R.string.celsius)
            "fahrenheit" -> getString(R.string.fahrenheit)
            else -> null
        }
        nativeUnitText.setTextIfChanged(
            unitLabel?.let { getString(R.string.native_unit_status, it, displayUnit.label) }
                ?: getString(R.string.native_unit_unknown),
        )
        val fan = when (reading.fanMode) {
            "auto" -> getString(R.string.fan_auto_reported)
            "off" -> getString(R.string.fan_off_reported)
            "manual" -> reading.fanPercent?.let {
                getString(R.string.fan_manual_reported, it)
            } ?: getString(R.string.fan_mode_reported, getString(R.string.manual))
            else -> reading.fanRaw?.let {
                getString(R.string.fan_unclassified_raw, "%04x".format(Locale.ROOT, it))
            } ?: getString(R.string.unknown)
        }
        fanStatusText.setTextIfChanged(fan)
        controllerTimerStatusText.setTextIfChanged(
            reading.controllerTimerMinutes?.let { minutes ->
                getString(R.string.controller_timer_reported, "%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60))
            } ?: if (reading.timerRaw.equals("1000", ignoreCase = true)) {
                getString(R.string.controller_timer_not_set)
            } else {
                getString(R.string.controller_timer_unknown)
            },
        )
        val alarmText = when (reading.alarm) {
            true -> getString(R.string.alarm_active)
            false -> getString(R.string.alarm_not_reported_active)
            null -> getString(R.string.unknown)
        }
        alarmStatusText.setTextIfChanged(alarmText)
        val messageCode = reading.controllerErrorCode
        controllerMessageStatusText.setTextIfChanged(
            messageCode?.let { getString(R.string.controller_message_reported, it) }
                ?: getString(R.string.controller_message_not_reported),
        )
        val helpResource = ControllerMessageHelp.resourceId(messageCode)
        controllerMessageHelpText.text = helpResource?.let { getString(it) }
            ?: if (messageCode == null) "" else getString(R.string.controller_message_generic_help)
        controllerMessageHelpText.visibility = if (messageCode == null) View.GONE else View.VISIBLE
        val alarmColor = getColor(if (reading.alarm == true) R.color.akorn_alarm else R.color.akorn_ink)
        if (alarmStatusText.currentTextColor != alarmColor) alarmStatusText.setTextColor(alarmColor)
    }

    private fun showCookSessions() {
        val sessions = cookSessions.snapshot().asReversed()
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.cook_sessions)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.export_sessions) { _, _ -> exportCookSessions(sessions) }
            .setNeutralButton(R.string.clear_session_history) { _, _ -> confirmClearCookSessions() }
        if (sessions.isEmpty()) {
            builder.setMessage(R.string.no_saved_sessions)
        } else {
            builder.setItems(sessions.map(::cookSessionLabel).toTypedArray()) { _, index ->
                showCookSession(sessions[index])
            }
        }
        val dialog = builder.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = sessions.any { it.samples.isNotEmpty() }
    }

    private fun exportCookSessions(sessions: List<CookSession>) {
        if (sessions.none { it.samples.isNotEmpty() }) return
        pendingCookSessionCsv = CookSessionCsv.encode(sessions)
        val timestamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "open-akorn-sessions-$timestamp.csv")
        }
        try {
            startActivityForResult(intent, REQUEST_CREATE_SESSION_CSV)
        } catch (_: ActivityNotFoundException) {
            pendingCookSessionCsv = null
            Toast.makeText(this, R.string.session_export_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun cookSessionLabel(session: CookSession): String {
        val started = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(session.startedAtEpochMillis))
        val end = session.endedAtEpochMillis ?: System.currentTimeMillis()
        val elapsed = (end - session.startedAtEpochMillis).coerceAtLeast(0L)
        val minutes = elapsed / 60_000L
        val duration = if (minutes >= 60) getString(R.string.session_duration_hours, minutes / 60, minutes % 60)
            else getString(R.string.session_duration_minutes, minutes)
        val transport = if (session.source == "tcp") getString(R.string.session_wifi) else getString(R.string.session_bluetooth)
        val suffix = if (session.endedAtEpochMillis == null) getString(R.string.session_in_progress) else duration
        return getString(R.string.session_list_item, started, transport, suffix, session.samples.size)
    }

    private fun showCookSession(session: CookSession) {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
        }
        content.addView(TextView(this).apply {
            text = getString(R.string.session_graph_note)
            textSize = 13f
            setPadding(0, 0, 0, (8 * resources.displayMetrics.density).toInt())
        })
        content.addView(TemperatureGraphView(this).apply {
            submit(session.samples)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (220 * resources.displayMetrics.density).toInt(),
            )
        })
        AlertDialog.Builder(this)
            .setTitle(cookSessionLabel(session))
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun confirmClearCookSessions() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clear_session_history)
            .setMessage(R.string.clear_session_history_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.clear_history) { _, _ ->
                cookSessions.clear()
                Toast.makeText(this, R.string.session_history_cleared, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun promptCookTimer() {
        val minutesInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.timer_minutes_hint)
            setText("60")
            selectAll()
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(this).apply {
            setPadding(padding, 0, padding, 0)
            addView(minutesInput)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.set_local_timer)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val minutes = minutesInput.text.toString().toLongOrNull()
                if (minutes == null || minutes !in 1L..1440L) {
                    Toast.makeText(this, R.string.timer_minutes_hint, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val now = SystemClock.elapsedRealtime()
                CookTimerNotifications.cancel(this)
                cookTimer.start(minutes * 60_000L, now)
                timerFinishAnnounced = false
                timerNotificationScheduled = false
                if (Build.VERSION.SDK_INT >= 33 && !CookTimerNotifications.canPost(this)) {
                    showDetail(getString(R.string.timer_notification_permission_pending))
                    requestPermissions(
                        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                        NOTIFICATION_PERMISSION_REQUEST,
                    )
                } else {
                    timerNotificationScheduled = CookTimerNotifications.schedule(this, now + minutes * 60_000L)
                }
                renderCookTimer()
            }
            .show()
    }

    private fun toggleProbeTargetAlerts() {
        if (probeTargetAlertsEnabled) {
            setProbeTargetAlertsEnabled(false)
            return
        }
        if (ProbeTargetNotifications.canPost(this)) {
            setProbeTargetAlertsEnabled(true)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestProbeTargetAlertsAfterPermission = true
            showDetail(getString(R.string.probe_target_notification_permission_pending))
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST,
            )
            return
        }
        showDetail(getString(R.string.probe_target_notification_permission_denied))
    }

    private fun togglePitTargetAlerts() {
        if (pitTargetAlertsEnabled) {
            setPitTargetAlertsEnabled(false)
            return
        }
        if (ProbeTargetNotifications.canPost(this)) {
            setPitTargetAlertsEnabled(true)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPitTargetAlertsAfterPermission = true
            showDetail(getString(R.string.pit_target_notification_permission_pending))
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
            return
        }
        showDetail(getString(R.string.pit_target_notification_permission_denied))
    }

    private fun loadChamberAlertConfig(): ChamberAlertConfig {
        val saved = ChamberAlertConfig(
            highC = localPreferences.getFloat("chamber_high_c_v1", 300f).toDouble(),
            lowC = localPreferences.getFloat("chamber_low_c_v1", 60f).toDouble(),
            dwellSeconds = localPreferences.getInt("chamber_dwell_seconds_v1", 120),
            hysteresisC = localPreferences.getFloat("chamber_hysteresis_c_v1", 5f).toDouble(),
        )
        return saved.takeIf { it.isValid() } ?: ChamberAlertConfig()
    }

    private fun promptChamberAlertConfig() {
        val config = chamberAlertConfig
        fun decimalInput(value: Double, hint: Int) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(value.toString())
            this.hint = getString(hint)
            setSelectAllOnFocus(true)
        }
        val high = decimalInput(config.highC, R.string.chamber_high_c)
        val low = decimalInput(config.lowC, R.string.chamber_low_c)
        val dwell = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(config.dwellSeconds.toString())
            hint = getString(R.string.chamber_dwell_seconds)
            setSelectAllOnFocus(true)
        }
        val hysteresis = decimalInput(config.hysteresisC, R.string.chamber_hysteresis_c)
        val enabled = CheckBox(this).apply {
            text = getString(R.string.chamber_alert_enabled)
            isChecked = chamberAlertsEnabled
            isEnabled = LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            addView(high)
            addView(low)
            addView(dwell)
            addView(hysteresis)
            addView(enabled)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.chamber_alert_dialog_title)
            .setView(ScrollView(this).apply { addView(content) })
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val candidate = ChamberAlertConfig(
                    highC = high.text.toString().toDoubleOrNull() ?: Double.NaN,
                    lowC = low.text.toString().toDoubleOrNull() ?: Double.NaN,
                    dwellSeconds = dwell.text.toString().toIntOrNull() ?: -1,
                    hysteresisC = hysteresis.text.toString().toDoubleOrNull() ?: Double.NaN,
                )
                if (!candidate.isValid()) {
                    Toast.makeText(this, R.string.chamber_alert_invalid, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                chamberAlertConfig = candidate
                localPreferences.edit()
                    .putFloat("chamber_high_c_v1", candidate.highC.toFloat())
                    .putFloat("chamber_low_c_v1", candidate.lowC.toFloat())
                    .putInt("chamber_dwell_seconds_v1", candidate.dwellSeconds)
                    .putFloat("chamber_hysteresis_c_v1", candidate.hysteresisC.toFloat())
                    .apply()
                chamberDriftAlertTracker.reset()
                if (!enabled.isChecked || !LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED) {
                    setChamberAlertsEnabled(false)
                    if (!LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED) showDetail(getString(R.string.chamber_alert_validation_pending))
                } else if (ChamberDriftNotifications.canPost(this)) {
                    setChamberAlertsEnabled(true)
                } else if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestChamberAlertsAfterPermission = true
                    showDetail(getString(R.string.chamber_permission_pending))
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
                } else {
                    setChamberAlertsEnabled(false)
                    showDetail(getString(R.string.probe_target_notification_permission_denied))
                }
            }
            .show()
    }

    private fun setChamberAlertsEnabled(enabled: Boolean) {
        chamberAlertsEnabled = enabled
        localPreferences.edit().putBoolean("chamber_alerts_enabled_v1", enabled).apply()
        chamberDriftAlertTracker.reset()
        showDetail(getString(if (enabled) R.string.chamber_alert_enabled else R.string.chamber_alert_disabled))
    }

    private fun sendChamberAlertTest() {
        if (ChamberDriftNotifications.canPost(this)) {
            ChamberDriftNotifications.showTest(this)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestChamberTestAfterPermission = true
            showDetail(getString(R.string.chamber_test_permission_pending))
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
            return
        }
        showDetail(getString(R.string.probe_target_notification_permission_denied))
    }

    private fun shareSanitisedDiagnostics() {
        val now = SystemClock.elapsedRealtime()
        val snapshot = store.snapshot(now)
        val version = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"
        } catch (_: Exception) { "unknown" }
        val nativeUnit = snapshot.reading?.nativeUnit?.takeIf { it == "celsius" || it == "fahrenheit" } ?: "unknown"
        val age = snapshot.ageSeconds?.takeIf { it.isFinite() }?.let { "%.1f s".format(Locale.ROOT, it) } ?: "unknown"
        val lastSeen = snapshot.ageSeconds?.takeIf { it.isFinite() }?.let {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(System.currentTimeMillis() - (it * 1_000).toLong()))
        } ?: "unknown"
        val report = listOf(
            "Open-Akorn connection diagnostics",
            "App version: $version",
            "Android API: ${Build.VERSION.SDK_INT}",
            "Connection: ${snapshot.source}",
            "Profile: device-local selection; endpoint redacted",
            "Status: ${snapshot.state.wireValue}",
            "Reading age: $age",
            "Last seen: $lastSeen",
            "Controller unit: $nativeUnit",
            "Valid frames: ${snapshot.validFrameCount}",
            "Rejected frames: ${snapshot.rejectedFrameCount}",
            "Last rejected frame: ${snapshot.lastRejectedFrameCode ?: "none"}",
            "Reconnects: ${snapshot.reconnectCount}",
            "Last error: ${snapshot.lastErrorCode ?: "none"}",
            "Protocol profile: APK 2.0.8-derived 20-byte status; validation static only",
            "APK-derived fields: status bytes 14–15, fan bytes 16–17, timer bytes 4–5; message ${snapshot.reading?.controllerErrorCode ?: "not reported"}; alarm unknown; meaning static/unverified",
            "Fixture provenance: ${if (snapshot.demo) "shared synthetic fixture" else "candidate live transport; not physically verified"}",
            "Mode: ${if (snapshot.demo) "simulation" else "read-only monitor"}",
            "Protocol: local TCP/BLE status only; writes disabled",
        ).joinToString("\n")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.diagnostics_subject))
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.diagnostics_chooser)))
    }

    private fun setProbeTargetAlertsEnabled(enabled: Boolean) {
        probeTargetAlertsEnabled = enabled
        localPreferences.edit().putBoolean("probe_target_alerts_v1", enabled).apply()
        probeTargetAlertTracker.reset()
        if (!enabled) ProbeTargetNotifications.cancel(this)
        renderProbeTargetAlertControl()
        showDetail(
            getString(
                if (enabled) R.string.probe_target_alerts_enabled_detail
                else R.string.probe_target_alerts_disabled_detail,
            ),
        )
    }

    private fun setPitTargetAlertsEnabled(enabled: Boolean) {
        pitTargetAlertsEnabled = enabled
        localPreferences.edit().putBoolean("pit_target_alerts_v1", enabled).apply()
        pitTargetAlertTracker.reset()
        if (!enabled) ProbeTargetNotifications.cancelPitTarget(this)
        renderPitTargetAlertControl()
        showDetail(getString(if (enabled) R.string.pit_target_alerts_enabled_detail else R.string.pit_target_alerts_disabled_detail))
    }

    private fun renderProbeTargetAlertControl() {
        if (!::probeTargetAlertsButton.isInitialized) return
        val text = when {
            probeTargetAlertsEnabled && ProbeTargetNotifications.canPost(this) -> R.string.probe_target_alerts_enabled
            probeTargetAlertsEnabled -> R.string.probe_target_alerts_blocked
            else -> R.string.enable_probe_target_alerts
        }
        probeTargetAlertsButton.setText(text)
    }

    private fun renderPitTargetAlertControl() {
        if (!::pitTargetAlertsButton.isInitialized) return
        val text = when {
            pitTargetAlertsEnabled && ProbeTargetNotifications.canPost(this) -> R.string.pit_target_alert_enabled
            pitTargetAlertsEnabled -> R.string.pit_target_alert_blocked
            else -> R.string.enable_pit_target_alert
        }
        pitTargetAlertsButton.setText(text)
    }

    private fun renderCookTimer() {
        val now = SystemClock.elapsedRealtime()
        val remaining = cookTimer.remainingMillis(now)
        if (remaining == null) {
            cookTimerText.setTextIfChanged(getString(R.string.timer_not_running))
            return
        }
        if (cookTimer.isFinished(now)) {
            cookTimerText.setTextIfChanged(getString(R.string.timer_finished))
            if (!timerFinishAnnounced) {
                timerFinishAnnounced = true
                if (!timerNotificationScheduled || !CookTimerNotifications.canPost(this)) {
                    Toast.makeText(this, R.string.timer_finished, Toast.LENGTH_LONG).show()
                }
                timerNotificationScheduled = false
            }
            return
        }
        val totalSeconds = (remaining + 999L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val formatted = if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
        cookTimerText.setTextIfChanged(getString(R.string.timer_remaining, formatted))
    }

    private fun displayTemperature(
        probe: ProbeReading,
        target: Boolean,
        nativeUnit: String,
        unit: DisplayUnit,
    ): String {
        val converted = temperatureForDisplay(
            valueC = if (target) probe.targetC else probe.currentC,
            valueF = if (target) probe.targetF else probe.currentF,
            nativeUnit = nativeUnit,
            displayUnit = unit,
        ) ?: return getString(R.string.temperature_missing, unit.suffix)
        return getString(
            R.string.temperature_value,
            String.format(Locale.getDefault(), "%.1f", converted),
            unit.suffix,
        )
    }

    private fun showDetail(message: String) {
        detailText.setTextIfChanged(message)
    }

    private fun TextView.setTextIfChanged(value: CharSequence) {
        if (text.toString() != value.toString()) text = value
    }

    companion object {
        private const val RESUME_READ_ONLY_SESSION_KEY = "resume_read_only_session_v1"
        private const val RESUME_BOOT_COUNT_KEY = "resume_read_only_session_boot_count_v1"
        private const val PROCESS_INSTANCE_STATE_KEY = "process_instance_id_v1"
        private const val ACTIVITY_SESSION_STATE_KEY = "activity_session_state_v1"
        private val PROCESS_INSTANCE_ID = UUID.randomUUID().toString()
        private const val BLE_PERMISSION_REQUEST = 4801
        private const val NOTIFICATION_PERMISSION_REQUEST = 4802
        private const val REQUEST_CREATE_SESSION_CSV = 7401
        private const val BLE_SCAN_TIMEOUT_MS = 12_000L
        private const val BLE_DISCOVERY_TIMEOUT_MS = 8_000L
        private const val BLE_CONNECT_TIMEOUT_MS = 15_000L
        private const val BACKGROUND_RENDER_INTERVAL_MS = 2_000L
        private const val OPEN_LID_DEMO_SAMPLE_INTERVAL_MILLIS = 1_000L
        private const val OPEN_LID_DEMO_ACK_DELAY_MILLIS = 350L
    }
}
