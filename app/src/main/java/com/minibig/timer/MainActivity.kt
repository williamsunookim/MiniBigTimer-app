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
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.minibig.timer.databinding.ActivityMainBinding
import com.minibig.timer.databinding.DialogDeviceSettingsBinding
import com.minibig.timer.databinding.DialogScheduleBinding
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: PrefsStore
    private lateinit var adapter: ScheduleAdapter
    private val mainHandler = Handler(Looper.getMainLooper())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isNotEmpty()) {
            Toast.makeText(this, "블루투스 및 알림 권한을 허용해야 정상 작동합니다.", Toast.LENGTH_LONG).show()
        }
    }

    private val logUpdateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUi()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = PrefsStore(this)

        adapter = ScheduleAdapter(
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
                        Toast.makeText(this, "${updated.formattedTime()} 예약 활성화", Toast.LENGTH_SHORT).show()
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
        binding.rvSchedules.adapter = adapter

        binding.btnScan.setOnClickListener {
            if (hasBlePermissions()) {
                startScanDialog()
            } else {
                requestRequiredPermissions()
            }
        }

        binding.btnDeviceSettings.setOnClickListener { showDeviceSettingsDialog() }

        binding.btnTurnOn.setOnClickListener { triggerImmediateCommand(true) }
        binding.btnTurnOff.setOnClickListener { triggerImmediateCommand(false) }

        binding.fabAddSchedule.setOnClickListener {
            if (store.getDevice() == null) {
                Toast.makeText(this, "먼저 [기기 스캔]으로 미니빅 기기를 등록해 주세요.", Toast.LENGTH_SHORT).show()
            }
            showScheduleDialog(null)
        }

        binding.btnClearLogs.setOnClickListener {
            store.clearLogs()
            refreshUi()
        }

        binding.btnBatteryOptimize.setOnClickListener { requestBatteryOptimizationExemption() }

        requestRequiredPermissions()
        ScheduleManager.rescheduleAll(this)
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
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(logUpdateReceiver)
        } catch (_: Exception) {
        }
    }

    private fun refreshUi() {
        val device = store.getDevice()
        if (device == null) {
            binding.tvDeviceName.text = "등록된 미니빅 기기 없음"
            binding.tvDeviceInfo.text = "기기 스캔을 눌러 미니빅 스위치를 연결하세요"
        } else {
            val mode = if (device.isLegacy) "Legacy (0x02)" else "Modern (0x2A, DP=${device.dpId})"
            binding.tvDeviceName.text = device.name
            binding.tvDeviceInfo.text = "MAC: ${device.address} · IDV: ${device.idvHex} · $mode"
        }

        val schedules = store.getSchedules()
        binding.tvScheduleCount.text = "${schedules.size}개"
        binding.tvEmptySchedules.visibility = if (schedules.isEmpty()) View.VISIBLE else View.GONE
        adapter.submitList(schedules)

        val logs = store.getLogs()
        binding.tvLogs.text = if (logs.isEmpty()) {
            "로그가 아직 없습니다."
        } else {
            logs.joinToString("\n")
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoring = pm.isIgnoringBatteryOptimizations(packageName)
        binding.btnBatteryOptimize.text = if (ignoring) "절전 해제됨" else "절전 해제"
    }

    private fun triggerImmediateCommand(turnOn: Boolean) {
        if (!hasBlePermissions()) {
            requestRequiredPermissions()
            return
        }
        if (store.getDevice() == null) {
            Toast.makeText(this, "먼저 [기기 스캔]으로 미니빅 기기를 등록하세요.", Toast.LENGTH_SHORT).show()
            return
        }
        val serviceIntent = Intent(this, BleCommandService::class.java).apply {
            putExtra(ScheduleManager.EXTRA_TURN_ON, turnOn)
            putExtra(ScheduleManager.EXTRA_SCHEDULE_ID, -1)
            putExtra(ScheduleManager.EXTRA_LABEL, "수동 버튼")
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        Toast.makeText(
            this,
            if (turnOn) "불 켜기 명령 전송 중..." else "불 끄기 명령 전송 중...",
            Toast.LENGTH_SHORT
        ).show()
    }

    @SuppressLint("MissingPermission")
    private fun startScanDialog() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val btAdapter = manager.adapter
        if (btAdapter == null || !btAdapter.isEnabled) {
            Toast.makeText(this, "휴대폰 블루투스를 먼저 켜 주세요.", Toast.LENGTH_SHORT).show()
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
                    val modeTag = if (adv.isLegacy) "Legacy" else "Modern"
                    displayLabels.add("$name\n$addr · IDV:${adv.idvHex} ($modeTag)")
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
            .setTitle("미니빅 기기 검색 중... (10초)")
            .setAdapter(arrayAdapter) { _, which ->
                stopScan()
                val selected = foundDevices.values.elementAtOrNull(which) ?: return@setAdapter
                store.saveDevice(selected)
                store.appendLog("기기 등록: ${selected.name} (IDV=${selected.idvHex})")
                refreshUi()
                Toast.makeText(this, "${selected.name} 등록 완료!", Toast.LENGTH_SHORT).show()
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
                    if (foundDevices.isEmpty()) "검색된 미니빅 기기가 없습니다"
                    else "검색 완료 (기기를 선택하세요)"
                )
            }
        }, 10_000L)
    }

    private fun showDeviceSettingsDialog() {
        val current = store.getDevice()
        if (current == null) {
            Toast.makeText(this, "먼저 기기를 스캔해 등록해 주세요.", Toast.LENGTH_SHORT).show()
            return
        }

        val dlgBinding = DialogDeviceSettingsBinding.inflate(LayoutInflater.from(this))
        dlgBinding.etIdv.setText(current.idvHex)
        dlgBinding.etDpId.setText(current.dpId.toString())
        dlgBinding.switchLegacy.isChecked = current.isLegacy

        MaterialAlertDialogBuilder(this)
            .setTitle("미니빅 프로토콜 상세 설정")
            .setView(dlgBinding.root)
            .setPositiveButton("저장") { _, _ ->
                val newIdv = dlgBinding.etIdv.text?.toString()?.trim()?.uppercase()
                    ?.ifBlank { current.idvHex } ?: current.idvHex
                val newDp = dlgBinding.etDpId.text?.toString()?.toIntOrNull() ?: 0
                val updated = current.copy(
                    idvHex = newIdv.padStart(4, '0').take(4),
                    dpId = newDp,
                    isLegacy = dlgBinding.switchLegacy.isChecked
                )
                store.saveDevice(updated)
                store.appendLog("프로토콜 설정 변경: IDV=${updated.idvHex}, Legacy=${updated.isLegacy}, DP=${updated.dpId}")
                refreshUi()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun showScheduleDialog(editing: ScheduleItem?) {
        val dlgBinding = DialogScheduleBinding.inflate(LayoutInflater.from(this))
        dlgBinding.timePicker.setIs24HourView(true)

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
            if (editing.turnOn) dlgBinding.rbOn.isChecked = true else dlgBinding.rbOff.isChecked = true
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
            .setTitle(if (editing == null) "새 예약 추가" else "예약 수정")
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
                    turnOn = dlgBinding.rbOn.isChecked,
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
                    .setMessage("정해진 시각에 정확히 불을 켜고 끄려면 '알람 및 리마인더' 권한을 허용해 주세요.")
                    .setPositiveButton("설정으로 이동") { _, _ ->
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
            Toast.makeText(this, "이미 배터리 최적화가 해제되어 있습니다.", Toast.LENGTH_SHORT).show()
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
