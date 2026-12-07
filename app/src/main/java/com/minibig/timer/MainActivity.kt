package com.minibig.timer

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.minibig.timer.databinding.ActivityMainBinding
import com.minibig.timer.databinding.DialogCustomTimerBinding
import com.minibig.timer.databinding.DialogLogsBinding
import com.minibig.timer.databinding.DialogScheduleBinding
import java.util.Calendar
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: PrefsStore
    private lateinit var scheduleAdapter: ScheduleAdapter
    private lateinit var timerAdapter: TimerAdapter
    private val mainHandler = Handler(Looper.getMainLooper())
    private val batteryExecutor = Executors.newSingleThreadExecutor()
    private val isReadingBattery = AtomicBoolean(false)

    private var isTimerTab = true
    private var selectedTimerTurnOn = false
    private var selectedTimerMinutes = 30

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isNotEmpty()) {
            Toast.makeText(this, "블루투스 및 알림 권한을 허용해 주세요.", Toast.LENGTH_LONG).show()
        }
    }

    private val logUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUi()
        }
    }

    private val timerTicker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            val timers = store.getTimers()
            if (timers.isNotEmpty()) {
                val hasExpired = timers.any { now >= it.triggerAtMillis + 3000L }
                if (hasExpired) {
                    val active = timers.filter { now < it.triggerAtMillis + 3000L }
                    store.saveTimers(active)
                    refreshUi()
                } else {
                    timerAdapter.tick()
                }
            }
            updateTimerEstimateText()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        store = PrefsStore(this)

        timerAdapter = TimerAdapter(
            onCancel = { item ->
                ScheduleManager.cancel(this, item.id)
                store.removeTimer(item.id)
                store.appendLog("타이머 취소: ${item.label}")
                refreshUi()
                Toast.makeText(this, "타이머 취소됨", Toast.LENGTH_SHORT).show()
            }
        )
        binding.rvTimers.layoutManager = LinearLayoutManager(this)
        binding.rvTimers.adapter = timerAdapter
        binding.rvTimers.itemAnimator = null

        scheduleAdapter = ScheduleAdapter(
            onToggle = { item, enabled ->
                val list = store.getSchedules()
                val idx = list.indexOfFirst { it.id == item.id }
                if (idx != -1) {
                    val updated = list[idx].copy(enabled = enabled)
                    list[idx] = updated
                    store.saveSchedules(list)
                    if (enabled) {
                        ensureExactAlarmPermission()
                        ScheduleManager.schedule(this, updated)
                        Toast.makeText(this, "${updated.formattedTime()} 예약 ON", Toast.LENGTH_SHORT).show()
                    } else {
                        ScheduleManager.cancel(this, updated.id)
                    }
                    refreshUi()
                }
            },
            onEdit = { item -> showScheduleDialog(item) },
            onDelete = { item ->
                ScheduleManager.cancel(this, item.id)
                val list = store.getSchedules().filterNot { it.id == item.id }
                store.saveSchedules(list)
                refreshUi()
            }
        )
        binding.rvSchedules.layoutManager = LinearLayoutManager(this)
        binding.rvSchedules.adapter = scheduleAdapter

        // 상단 헤더 버튼
        binding.cardDevicePill.setOnClickListener {
            if (hasBlePermissions()) {
                startScanDialog()
            } else {
                requestRequiredPermissions()
            }
        }
        binding.cardBatteryPill.setOnClickListener {
            fetchBatteryLevel(userInitiated = true)
        }
        binding.btnBatteryOptimize.setOnClickListener { requestBatteryOptimizationExemption() }
        binding.btnLogs.setOnClickListener { showLogsDialog() }

        // 메인 비주얼 ON/OFF 타일
        binding.cardTurnOn.setOnClickListener {
            animateTilePress(it)
            triggerImmediateCommand(true)
        }
        binding.cardTurnOff.setOnClickListener {
            animateTilePress(it)
            triggerImmediateCommand(false)
        }

        // 2-모드 탭 전환 (타이머 / 시간 예약)
        binding.tabTimer.setOnClickListener { selectTab(true) }
        binding.tabSchedule.setOnClickListener { selectTab(false) }

        // 카운트다운 타이머 UI 제어
        binding.btnTimerActionOff.setOnClickListener {
            selectedTimerTurnOn = false
            updateTimerBuilderUi()
        }
        binding.btnTimerActionOn.setOnClickListener {
            selectedTimerTurnOn = true
            updateTimerBuilderUi()
        }
        binding.btnMinus5.setOnClickListener {
            selectedTimerMinutes = (selectedTimerMinutes - 5).coerceAtLeast(1)
            updateTimerBuilderUi()
        }
        binding.btnPlus5.setOnClickListener {
            selectedTimerMinutes = (selectedTimerMinutes + 5).coerceAtMost(23 * 60 + 59)
            updateTimerBuilderUi()
        }
        binding.layoutDurationTap.setOnClickListener { showCustomTimerDialog() }
        binding.btnPreset5.setOnClickListener {
            selectedTimerMinutes = 5
            updateTimerBuilderUi()
        }
        binding.btnPreset15.setOnClickListener {
            selectedTimerMinutes = 15
            updateTimerBuilderUi()
        }
        binding.btnPreset30.setOnClickListener {
            selectedTimerMinutes = 30
            updateTimerBuilderUi()
        }
        binding.btnPreset60.setOnClickListener {
            selectedTimerMinutes = 60
            updateTimerBuilderUi()
        }
        binding.btnStartTimer.setOnClickListener { startCountdownTimer() }

        // 시간 예약 추가 FAB
        binding.fabAddSchedule.setOnClickListener {
            if (store.getDevice() == null) {
                Toast.makeText(this, "먼저 상단에서 미니빅 기기를 연결해 주세요.", Toast.LENGTH_SHORT).show()
            }
            showScheduleDialog(null)
        }

        requestRequiredPermissions()
        ScheduleManager.rescheduleAll(this)
        selectTab(true)
        updateTimerBuilderUi()
        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(BleCommandService.ACTION_LOG_UPDATED)
        ContextCompat.registerReceiver(
            this,
            logUpdateReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        refreshUi()
        mainHandler.removeCallbacks(timerTicker)
        mainHandler.post(timerTicker)

        val device = store.getDevice()
        if (device != null && hasBlePermissions()) {
            val stale = store.getBatteryPercent() == null ||
                (System.currentTimeMillis() - store.getBatteryUpdatedAt() > 15 * 60_000L)
            if (stale) {
                fetchBatteryLevel(userInitiated = false)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(timerTicker)
        try {
            unregisterReceiver(logUpdateReceiver)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        batteryExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun animateTilePress(view: View) {
        view.animate()
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(75L)
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(110L)
                    .start()
            }
            .start()
    }

    private fun selectTab(timerTab: Boolean) {
        isTimerTab = timerTab
        val density = resources.displayMetrics.density
        val activeBg = GradientDrawable().apply {
            cornerRadius = 9f * density
            setColor(ContextCompat.getColor(this@MainActivity, R.color.surface_card))
        }

        val activeText = ContextCompat.getColor(this, R.color.text_primary)
        val inactiveText = ContextCompat.getColor(this, R.color.text_secondary)

        if (timerTab) {
            binding.tabTimer.background = activeBg
            binding.tabSchedule.background = null
            binding.ivTabTimer.setColorFilter(activeText)
            binding.tvTabTimer.setTextColor(activeText)
            binding.ivTabSchedule.setColorFilter(inactiveText)
            binding.tvTabSchedule.setTextColor(inactiveText)
            binding.panelTimer.visibility = View.VISIBLE
            binding.panelSchedule.visibility = View.GONE
            binding.fabAddSchedule.visibility = View.GONE
        } else {
            binding.tabTimer.background = null
            binding.tabSchedule.background = activeBg
            binding.ivTabTimer.setColorFilter(inactiveText)
            binding.tvTabTimer.setTextColor(inactiveText)
            binding.ivTabSchedule.setColorFilter(activeText)
            binding.tvTabSchedule.setTextColor(activeText)
            binding.panelTimer.visibility = View.GONE
            binding.panelSchedule.visibility = View.VISIBLE
            binding.fabAddSchedule.visibility = View.VISIBLE
        }
    }

    private fun updateTimerBuilderUi() {
        val accentOn = ContextCompat.getColor(this, R.color.accent_amber_soft)
        val accentOff = ContextCompat.getColor(this, R.color.accent_indigo)
        val muted = ContextCompat.getColor(this, R.color.text_secondary)
        val divider = ContextCompat.getColor(this, R.color.divider)
        val surfaceElevated = ContextCompat.getColor(this, R.color.surface_elevated)

        if (selectedTimerTurnOn) {
            binding.btnTimerActionOn.setCardBackgroundColor(ContextCompat.getColor(this, R.color.on_tint_bg))
            binding.btnTimerActionOn.strokeColor = accentOn
            binding.ivTimerActionOn.setColorFilter(accentOn)
            binding.tvTimerActionOn.setTextColor(accentOn)

            binding.btnTimerActionOff.setCardBackgroundColor(surfaceElevated)
            binding.btnTimerActionOff.strokeColor = divider
            binding.ivTimerActionOff.setColorFilter(muted)
            binding.tvTimerActionOff.setTextColor(muted)

            binding.btnStartTimer.backgroundTintList = ColorStateList.valueOf(accentOn)
            binding.btnStartTimer.setTextColor(Color.WHITE)
            binding.btnStartTimer.iconTint = ColorStateList.valueOf(Color.WHITE)
        } else {
            binding.btnTimerActionOff.setCardBackgroundColor(ContextCompat.getColor(this, R.color.off_tint_bg))
            binding.btnTimerActionOff.strokeColor = accentOff
            binding.ivTimerActionOff.setColorFilter(accentOff)
            binding.tvTimerActionOff.setTextColor(accentOff)

            binding.btnTimerActionOn.setCardBackgroundColor(surfaceElevated)
            binding.btnTimerActionOn.strokeColor = divider
            binding.ivTimerActionOn.setColorFilter(muted)
            binding.tvTimerActionOn.setTextColor(muted)

            binding.btnStartTimer.backgroundTintList = ColorStateList.valueOf(accentOff)
            binding.btnStartTimer.setTextColor(Color.WHITE)
            binding.btnStartTimer.iconTint = ColorStateList.valueOf(Color.WHITE)
        }

        binding.tvSelectedDuration.text = formatDurationKorean(selectedTimerMinutes)
        updateTimerEstimateText()

        val selectedPresetColor = if (selectedTimerTurnOn) {
            ContextCompat.getColor(this, R.color.on_tint_bg)
        } else {
            ContextCompat.getColor(this, R.color.off_tint_bg)
        }
        val selectedPresetText = if (selectedTimerTurnOn) accentOn else accentOff
        val normalText = ContextCompat.getColor(this, R.color.text_secondary)

        val presets = listOf(
            binding.btnPreset5 to 5,
            binding.btnPreset15 to 15,
            binding.btnPreset30 to 30,
            binding.btnPreset60 to 60
        )
        presets.forEach { (btn, mins) ->
            val selected = selectedTimerMinutes == mins
            btn.backgroundTintList = ColorStateList.valueOf(
                if (selected) selectedPresetColor else surfaceElevated
            )
            btn.setTextColor(if (selected) selectedPresetText else normalText)
        }
    }

    private fun updateTimerEstimateText() {
        val targetCal = Calendar.getInstance().apply {
            add(Calendar.MINUTE, selectedTimerMinutes)
        }
        val targetStr = String.format(
            "%02d:%02d",
            targetCal.get(Calendar.HOUR_OF_DAY),
            targetCal.get(Calendar.MINUTE)
        )
        val actionStr = if (selectedTimerTurnOn) "ON" else "OFF"
        binding.tvEstimatedTime.text = "$targetStr $actionStr · 탭하여 직접 설정"
    }

    private fun formatDurationKorean(totalMinutes: Int): String {
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h > 0 && m > 0 -> "${h}시간 ${m}분"
            h > 0 -> "${h}시간"
            else -> "${m}분"
        }
    }

    private fun startCountdownTimer() {
        if (!hasBlePermissions()) {
            requestRequiredPermissions()
            return
        }
        if (store.getDevice() == null) {
            Toast.makeText(this, "먼저 상단에서 미니빅 기기를 연결해 주세요.", Toast.LENGTH_SHORT).show()
            startScanDialog()
            return
        }

        ensureExactAlarmPermission()

        val durationMillis = selectedTimerMinutes * 60_000L
        val triggerAt = System.currentTimeMillis() + durationMillis
        val actionText = if (selectedTimerTurnOn) "ON" else "OFF"
        val durationLabel = formatDurationKorean(selectedTimerMinutes)

        val item = TimerItem(
            id = store.nextTimerId(),
            label = "$durationLabel 타이머",
            durationMillis = durationMillis,
            triggerAtMillis = triggerAt,
            turnOn = selectedTimerTurnOn
        )
        val list = store.getTimers()
        list.add(item)
        store.saveTimers(list)

        ScheduleManager.scheduleTimer(this, item)
        store.appendLog("타이머 시작: $durationLabel 후 $actionText (${item.formattedTargetTime()})")
        refreshUi()
        Toast.makeText(this, "$durationLabel 뒤 $actionText 예약됨", Toast.LENGTH_SHORT).show()
    }

    private fun showCustomTimerDialog() {
        val dlgBinding = DialogCustomTimerBinding.inflate(LayoutInflater.from(this))
        dlgBinding.npHours.minValue = 0
        dlgBinding.npHours.maxValue = 23
        dlgBinding.npHours.value = selectedTimerMinutes / 60

        dlgBinding.npMinutes.minValue = 0
        dlgBinding.npMinutes.maxValue = 59
        dlgBinding.npMinutes.value = selectedTimerMinutes % 60

        MaterialAlertDialogBuilder(this)
            .setTitle("타이머 시간 설정")
            .setView(dlgBinding.root)
            .setPositiveButton("적용") { _, _ ->
                val total = dlgBinding.npHours.value * 60 + dlgBinding.npMinutes.value
                selectedTimerMinutes = total.coerceAtLeast(1)
                updateTimerBuilderUi()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun refreshUi() {
        val device = store.getDevice()
        if (device == null) {
            binding.viewDeviceDot.setBackgroundResource(R.drawable.bg_dot_disconnected)
            binding.tvDeviceName.text = "기기 연결"
            binding.cardBatteryPill.visibility = View.GONE
        } else {
            binding.viewDeviceDot.setBackgroundResource(R.drawable.bg_dot_connected)
            binding.tvDeviceName.text = device.name
            binding.cardBatteryPill.visibility = View.VISIBLE
            renderBatteryPill()
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoring = pm.isIgnoringBatteryOptimizations(packageName)
        binding.btnBatteryOptimize.setColorFilter(
            ContextCompat.getColor(
                this,
                if (ignoring) R.color.accent_green else R.color.accent_amber
            )
        )

        val now = System.currentTimeMillis()
        val timers = store.getTimers().filter { it.triggerAtMillis + 3000L > now }
        timerAdapter.submitList(timers)
        binding.rvTimers.visibility = if (timers.isEmpty()) View.GONE else View.VISIBLE

        if (timers.isNotEmpty()) {
            val density = resources.displayMetrics.density
            binding.tvActiveTimerBadge.visibility = View.VISIBLE
            binding.tvActiveTimerBadge.text = timers.size.toString()
            binding.tvActiveTimerBadge.background = GradientDrawable().apply {
                cornerRadius = 8f * density
                setColor(ContextCompat.getColor(this@MainActivity, R.color.accent_indigo))
            }
        } else {
            binding.tvActiveTimerBadge.visibility = View.GONE
        }

        val schedules = store.getSchedules()
        binding.layoutEmptySchedules.visibility = if (schedules.isEmpty()) View.VISIBLE else View.GONE
        scheduleAdapter.submitList(schedules)
    }

    private fun renderBatteryPill() {
        val muted = ContextCompat.getColor(this, R.color.text_secondary)
        if (isReadingBattery.get()) {
            binding.cardBatteryPill.alpha = 0.6f
            binding.ivBatteryIcon.setImageResource(R.drawable.ic_battery_unknown)
            binding.ivBatteryIcon.setColorFilter(muted)
            binding.tvBatteryPercent.text = "..."
            binding.tvBatteryPercent.setTextColor(muted)
            return
        }

        binding.cardBatteryPill.alpha = 1.0f
        val pct = store.getBatteryPercent()
        if (pct == null) {
            binding.ivBatteryIcon.setImageResource(R.drawable.ic_battery_unknown)
            binding.ivBatteryIcon.setColorFilter(muted)
            binding.tvBatteryPercent.text = "--%"
            binding.tvBatteryPercent.setTextColor(muted)
            return
        }

        val (iconRes, colorRes) = when {
            pct >= 70 -> R.drawable.ic_battery_full to R.color.accent_green
            pct >= 30 -> R.drawable.ic_battery_mid to R.color.accent_amber_soft
            else -> R.drawable.ic_battery_low to R.color.accent_red
        }
        val tintColor = ContextCompat.getColor(this, colorRes)
        binding.ivBatteryIcon.setImageResource(iconRes)
        binding.ivBatteryIcon.setColorFilter(tintColor)
        binding.tvBatteryPercent.text = "${pct}%"
        binding.tvBatteryPercent.setTextColor(tintColor)
    }

    private fun fetchBatteryLevel(userInitiated: Boolean) {
        if (!hasBlePermissions()) {
            if (userInitiated) requestRequiredPermissions()
            return
        }
        val device = store.getDevice() ?: return
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val btAdapter = manager.adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            if (userInitiated) {
                Toast.makeText(this, "블루투스를 먼저 켜 주세요.", Toast.LENGTH_SHORT).show()
            }
            return
        }
        if (!isReadingBattery.compareAndSet(false, true)) return
        renderBatteryPill()

        batteryExecutor.execute {
            val res = BleExecutor.readBatteryLevel(applicationContext, device)
            if (res.success && res.percent != null) {
                store.saveBattery(res.percent)
            }
            mainHandler.post {
                isReadingBattery.set(false)
                if (!isFinishing && !isDestroyed) {
                    renderBatteryPill()
                    if (userInitiated) {
                        val msg = if (res.success && res.percent != null) {
                            "배터리 ${res.percent}%"
                        } else {
                            res.message
                        }
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun triggerImmediateCommand(turnOn: Boolean) {
        if (!hasBlePermissions()) {
            requestRequiredPermissions()
            return
        }
        if (store.getDevice() == null) {
            Toast.makeText(this, "먼저 상단에서 미니빅 기기를 연결해 주세요.", Toast.LENGTH_SHORT).show()
            startScanDialog()
            return
        }
        val serviceIntent = Intent(this, BleCommandService::class.java).apply {
            putExtra(ScheduleManager.EXTRA_IS_TIMER, false)
            putExtra(ScheduleManager.EXTRA_TURN_ON, turnOn)
            putExtra(ScheduleManager.EXTRA_SCHEDULE_ID, -1)
            putExtra(ScheduleManager.EXTRA_TIMER_ID, -1)
            putExtra(ScheduleManager.EXTRA_LABEL, "수동 버튼")
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        Toast.makeText(
            this,
            if (turnOn) "ON 전송 중..." else "OFF 전송 중...",
            Toast.LENGTH_SHORT
        ).show()
    }

    @SuppressLint("MissingPermission")
    private fun startScanDialog() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val btAdapter = manager.adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            Toast.makeText(this, "블루투스를 먼저 켜 주세요.", Toast.LENGTH_SHORT).show()
            return
        }
        val scanner = btAdapter.bluetoothLeScanner
        if (scanner == null) {
            Toast.makeText(this, "BLE 스캐너를 사용할 수 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }

        val foundDevices = LinkedHashMap<String, DeviceConfig>()
        val displayLabels = mutableListOf<String>()
        var listDialog: AlertDialog? = null

        val scanCallback = object : ScanCallback() {
            @SuppressLint("MissingPermission")
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val addr = result.device.address ?: return
                val name = result.scanRecord?.deviceName ?: result.device.name ?: "MiniBig ($addr)"
                val adv = MiniBigProtocol.parseAdvertisement(
                    name,
                    result.scanRecord?.manufacturerSpecificData
                )
                if (adv.isHubMini) return

                val cfg = DeviceConfig(
                    address = addr,
                    name = name,
                    idvHex = adv.idvHex,
                    isLegacy = adv.isLegacy,
                    dpId = 0
                )
                val isNew = !foundDevices.containsKey(addr)
                foundDevices[addr] = cfg
                if (isNew) {
                    displayLabels.add("$name\n$addr")
                    listDialog?.listView?.let { lv ->
                        @Suppress("UNCHECKED_CAST")
                        (lv.adapter as? android.widget.ArrayAdapter<String>)?.notifyDataSetChanged()
                    }
                }
            }
        }

        val arrayAdapter = android.widget.ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            displayLabels
        )

        val stopScan = {
            try {
                scanner.stopScan(scanCallback)
            } catch (_: Exception) {
            }
        }

        listDialog = MaterialAlertDialogBuilder(this)
            .setTitle("미니빅 기기 검색 중...")
            .setAdapter(arrayAdapter) { _, which ->
                stopScan()
                val selected = foundDevices.values.elementAtOrNull(which) ?: return@setAdapter
                store.saveDevice(selected)
                store.appendLog("기기 연결: ${selected.name}")
                refreshUi()
                Toast.makeText(this, "${selected.name} 연결됨", Toast.LENGTH_SHORT).show()
                fetchBatteryLevel(userInitiated = false)
            }
            .setNegativeButton("취소") { _, _ -> stopScan() }
            .setOnDismissListener { stopScan() }
            .show()

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(MiniBigProtocol.SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        scanner.startScan(listOf(filter), settings, scanCallback)

        mainHandler.postDelayed({
            stopScan()
            val dlg = listDialog
            if (dlg != null && dlg.isShowing) {
                dlg.setTitle(
                    if (foundDevices.isEmpty()) "검색된 기기가 없습니다"
                    else "기기를 선택하세요"
                )
            }
        }, 10_000L)
    }

    private fun showLogsDialog() {
        val dlgBinding = DialogLogsBinding.inflate(LayoutInflater.from(this))
        fun renderLogs() {
            val logs = store.getLogs()
            dlgBinding.tvLogs.text = if (logs.isEmpty()) {
                "기록이 없습니다."
            } else {
                logs.joinToString("\n")
            }
        }
        renderLogs()

        dlgBinding.btnClearLogs.setOnClickListener {
            store.clearLogs()
            renderLogs()
        }

        MaterialAlertDialogBuilder(this)
            .setView(dlgBinding.root)
            .setPositiveButton("닫기", null)
            .show()
    }

    private fun showScheduleDialog(editing: ScheduleItem?) {
        val dlgBinding = DialogScheduleBinding.inflate(LayoutInflater.from(this))
        dlgBinding.timePicker.setIs24HourView(true)

        var pickTurnOn = editing?.turnOn ?: false

        fun updateActionCards() {
            val accentOn = ContextCompat.getColor(this, R.color.accent_amber_soft)
            val accentOff = ContextCompat.getColor(this, R.color.accent_indigo)
            val muted = ContextCompat.getColor(this, R.color.text_secondary)
            val divider = ContextCompat.getColor(this, R.color.divider)
            val surfaceElevated = ContextCompat.getColor(this, R.color.surface_elevated)

            if (pickTurnOn) {
                dlgBinding.cardPickOn.setCardBackgroundColor(ContextCompat.getColor(this, R.color.on_tint_bg))
                dlgBinding.cardPickOn.strokeColor = accentOn
                dlgBinding.ivPickOn.setColorFilter(accentOn)
                dlgBinding.tvPickOn.setTextColor(accentOn)

                dlgBinding.cardPickOff.setCardBackgroundColor(surfaceElevated)
                dlgBinding.cardPickOff.strokeColor = divider
                dlgBinding.ivPickOff.setColorFilter(muted)
                dlgBinding.tvPickOff.setTextColor(muted)
            } else {
                dlgBinding.cardPickOff.setCardBackgroundColor(ContextCompat.getColor(this, R.color.off_tint_bg))
                dlgBinding.cardPickOff.strokeColor = accentOff
                dlgBinding.ivPickOff.setColorFilter(accentOff)
                dlgBinding.tvPickOff.setTextColor(accentOff)

                dlgBinding.cardPickOn.setCardBackgroundColor(surfaceElevated)
                dlgBinding.cardPickOn.strokeColor = divider
                dlgBinding.ivPickOn.setColorFilter(muted)
                dlgBinding.tvPickOn.setTextColor(muted)
            }
        }

        dlgBinding.cardPickOn.setOnClickListener {
            pickTurnOn = true
            updateActionCards()
        }
        dlgBinding.cardPickOff.setOnClickListener {
            pickTurnOn = false
            updateActionCards()
        }
        updateActionCards()

        val chipDayPairs = listOf(
            dlgBinding.chipMon to Calendar.MONDAY,
            dlgBinding.chipTue to Calendar.TUESDAY,
            dlgBinding.chipWed to Calendar.WEDNESDAY,
            dlgBinding.chipThu to Calendar.THURSDAY,
            dlgBinding.chipFri to Calendar.FRIDAY,
            dlgBinding.chipSat to Calendar.SATURDAY,
            dlgBinding.chipSun to Calendar.SUNDAY
        )

        if (editing != null) {
            dlgBinding.timePicker.hour = editing.hour
            dlgBinding.timePicker.minute = editing.minute
            dlgBinding.etLabel.setText(editing.label)
            chipDayPairs.forEach { (chip, calDay) ->
                chip.isChecked = (editing.daysMask and (1 shl (calDay - 1))) != 0
            }
        } else {
            val cal = Calendar.getInstance()
            dlgBinding.timePicker.hour = cal.get(Calendar.HOUR_OF_DAY)
            dlgBinding.timePicker.minute = cal.get(Calendar.MINUTE)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(if (editing == null) "시간 예약 추가" else "시간 예약 수정")
            .setView(dlgBinding.root)
            .setPositiveButton("저장") { _, _ ->
                var mask = 0
                chipDayPairs.forEach { (chip, calDay) ->
                    if (chip.isChecked) {
                        mask = mask or (1 shl (calDay - 1))
                    }
                }
                val item = ScheduleItem(
                    id = editing?.id ?: store.nextScheduleId(),
                    label = dlgBinding.etLabel.text?.toString()?.trim() ?: "",
                    hour = dlgBinding.timePicker.hour,
                    minute = dlgBinding.timePicker.minute,
                    turnOn = pickTurnOn,
                    daysMask = mask,
                    enabled = true
                )
                val list = store.getSchedules()
                val idx = list.indexOfFirst { it.id == item.id }
                if (idx != -1) list[idx] = item else list.add(item)
                store.saveSchedules(list)

                ensureExactAlarmPermission()
                ScheduleManager.schedule(this, item)
                store.appendLog("예약 저장: ${item.formattedTime()} (${if (item.turnOn) "ON" else "OFF"}, ${item.formattedDays()})")
                refreshUi()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestRequiredPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun ensureExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                MaterialAlertDialogBuilder(this)
                    .setTitle("정확한 알람 권한 필요")
                    .setMessage("정해진 시각에 정확히 실행하려면 '알람 및 리마인더' 권한을 허용해 주세요.")
                    .setPositiveButton("설정") { _, _ ->
                        startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:$packageName")
                            )
                        )
                    }
                    .setNegativeButton("나중에", null)
                    .show()
            }
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "배터리 최적화 해제됨", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
