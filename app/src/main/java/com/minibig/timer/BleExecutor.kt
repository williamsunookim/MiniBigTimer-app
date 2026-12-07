package com.minibig.timer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object BleExecutor {
    private val bleLock = ReentrantLock()

    data class Result(
        val success: Boolean,
        val message: String,
        val batteryPercent: Int? = null
    )

    data class BatteryResult(
        val success: Boolean,
        val percent: Int?,
        val message: String
    )

    @SuppressLint("MissingPermission")
    fun sendSwitchCommand(
        context: Context,
        deviceConfig: DeviceConfig,
        turnOn: Boolean,
        maxRetries: Int = 3
    ): Result = bleLock.withLock {
        val packet = MiniBigProtocol.buildSwitchPacket(
            idvHex = deviceConfig.idvHex,
            turnOn = turnOn,
            isLegacy = deviceConfig.isLegacy,
            dpId = deviceConfig.dpId
        )

        var lastError = "알 수 없는 오류"
        for (attempt in 1..maxRetries) {
            val res = attemptSwitchOnce(context, deviceConfig.address, packet)
            if (res.success) {
                return@withLock res
            }
            lastError = "시도 $attempt/$maxRetries 실패: ${res.message}"
            if (attempt < maxRetries) {
                try {
                    Thread.sleep(1500L)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        return@withLock Result(false, lastError)
    }

    @SuppressLint("MissingPermission")
    fun readBatteryLevel(
        context: Context,
        deviceConfig: DeviceConfig
    ): BatteryResult = bleLock.withLock {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter: BluetoothAdapter = manager.adapter
            ?: return@withLock BatteryResult(false, null, "블루투스 어댑터를 찾을 수 없음")
        if (!adapter.isEnabled) {
            return@withLock BatteryResult(false, null, "블루투스가 꺼져 있음")
        }

        val remoteDevice: BluetoothDevice = try {
            adapter.getRemoteDevice(deviceConfig.address)
        } catch (_: Exception) {
            return@withLock BatteryResult(false, null, "기기 주소 오류")
        }

        val readDpsPacket = MiniBigProtocol.buildReadDpsPacket(deviceConfig.idvHex)
        val latch = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val servicesStarted = AtomicBoolean(false)
        val resultRef = AtomicReference(BatteryResult(false, null, "응답 시간 초과"))
        val gattRef = AtomicReference<BluetoothGatt?>(null)
        val mainHandler = Handler(Looper.getMainLooper())

        fun complete(success: Boolean, percent: Int?, msg: String) {
            if (finished.compareAndSet(false, true)) {
                resultRef.set(BatteryResult(success, percent, msg))
                latch.countDown()
            }
        }

        var writeCharRef: BluetoothGattCharacteristic? = null
        var stdBatteryCharRef: BluetoothGattCharacteristic? = null

        fun tryStandardBatteryFallback(gatt: BluetoothGatt) {
            val stdChar = stdBatteryCharRef
            if (stdChar != null) {
                val ok = gatt.readCharacteristic(stdChar)
                if (!ok) {
                    complete(false, null, "배터리 읽기 실패")
                }
            } else {
                complete(false, null, "배터리 정보 미지원")
            }
        }

        fun performReadDpsWrite(gatt: BluetoothGatt) {
            val writeChar = writeCharRef
            if (writeChar == null) {
                tryStandardBatteryFallback(gatt)
                return
            }
            val writeType =
                if ((writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 &&
                    (writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
                ) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }

            val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(writeChar, readDpsPacket, writeType) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                writeChar.writeType = writeType
                @Suppress("DEPRECATION")
                writeChar.value = readDpsPacket
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(writeChar)
            }
            if (!ok) {
                tryStandardBatteryFallback(gatt)
            }
        }

        fun startServiceDiscoveryOnce(gatt: BluetoothGatt) {
            if (servicesStarted.compareAndSet(false, true)) {
                gatt.discoverServices()
            }
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                    complete(false, null, "기기 연결 실패")
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    // READ_DPS 응답이 20바이트를 넘을 수 있어 MTU 확장 요청
                    val mtuRequested = gatt.requestMtu(256)
                    if (!mtuRequested) {
                        startServiceDiscoveryOnce(gatt)
                    } else {
                        mainHandler.postDelayed({
                            if (!finished.get()) {
                                startServiceDiscoveryOnce(gatt)
                            }
                        }, 1500L)
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!finished.get()) {
                        complete(false, null, "연결이 끊어짐")
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                startServiceDiscoveryOnce(gatt)
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    complete(false, null, "기기 정보 확인 실패")
                    return
                }

                stdBatteryCharRef = gatt.getService(MiniBigProtocol.BATTERY_SERVICE_UUID)
                    ?.getCharacteristic(MiniBigProtocol.BATTERY_LEVEL_CHAR_UUID)

                if (deviceConfig.isLegacy) {
                    tryStandardBatteryFallback(gatt)
                    return
                }

                val service = gatt.getService(MiniBigProtocol.SERVICE_UUID)
                if (service == null) {
                    tryStandardBatteryFallback(gatt)
                    return
                }

                writeCharRef = service.getCharacteristic(MiniBigProtocol.WRITE_CHAR_UUID)
                val notifyChar = service.getCharacteristic(MiniBigProtocol.NOTIFY_CHAR_UUID)

                if (notifyChar != null) {
                    gatt.setCharacteristicNotification(notifyChar, true)
                    val cccd = notifyChar.getDescriptor(MiniBigProtocol.CCCD_UUID)
                    if (cccd != null) {
                        val descOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeDescriptor(
                                cccd,
                                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            ) == BluetoothGatt.GATT_SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(cccd)
                        }
                        if (!descOk) {
                            performReadDpsWrite(gatt)
                        }
                        return
                    }
                }
                performReadDpsWrite(gatt)
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                performReadDpsWrite(gatt)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    tryStandardBatteryFallback(gatt)
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                @Suppress("DEPRECATION")
                val data = characteristic.value ?: ByteArray(0)
                handleNotify(gatt, data)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleNotify(gatt, value)
            }

            private fun handleNotify(gatt: BluetoothGatt, value: ByteArray) {
                val parsed = MiniBigProtocol.parseResponse(value)
                val bat = parsed.dps[MiniBigProtocol.DP_BATTERY]
                if (bat != null && bat in 0..100) {
                    complete(true, bat, "배터리 ${bat}%")
                } else {
                    tryStandardBatteryFallback(gatt)
                }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                @Suppress("DEPRECATION")
                val data = characteristic.value ?: ByteArray(0)
                handleStdRead(status, data)
            }

            override fun onCharacteristicRead(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int
            ) {
                handleStdRead(status, value)
            }

            private fun handleStdRead(status: Int, value: ByteArray) {
                if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty()) {
                    val level = value[0].toInt() and 0xFF
                    if (level in 0..100) {
                        complete(true, level, "배터리 ${level}%")
                        return
                    }
                }
                complete(false, null, "배터리 정보 없음")
            }
        }

        mainHandler.post {
            val gatt = remoteDevice.connectGatt(
                context,
                false,
                callback,
                BluetoothDevice.TRANSPORT_LE
            )
            gattRef.set(gatt)
            if (gatt == null) {
                complete(false, null, "연결 초기화 실패")
            }
        }

        latch.await(10, TimeUnit.SECONDS)

        mainHandler.post {
            gattRef.get()?.let { g ->
                try {
                    g.disconnect()
                    g.close()
                } catch (_: Exception) {
                }
            }
        }
        return@withLock resultRef.get()
    }

    @SuppressLint("MissingPermission")
    private fun attemptSwitchOnce(
        context: Context,
        address: String,
        packet: ByteArray
    ): Result {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter: BluetoothAdapter = manager.adapter
            ?: return Result(false, "블루투스 어댑터를 찾을 수 없음")
        if (!adapter.isEnabled) {
            return Result(false, "블루투스가 꺼져 있음")
        }

        val remoteDevice: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (_: Exception) {
            return Result(false, "잘못된 기기 주소")
        }

        val latch = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val resultRef = AtomicReference(Result(false, "응답 시간 초과"))
        val gattRef = AtomicReference<BluetoothGatt?>(null)
        val mainHandler = Handler(Looper.getMainLooper())

        fun complete(success: Boolean, msg: String, batteryPercent: Int? = null) {
            if (finished.compareAndSet(false, true)) {
                resultRef.set(Result(success, msg, batteryPercent))
                latch.countDown()
            }
        }

        var writeCharRef: BluetoothGattCharacteristic? = null

        fun performWrite(gatt: BluetoothGatt) {
            val writeChar = writeCharRef
            if (writeChar == null) {
                complete(false, "기기 제어 채널을 찾을 수 없음")
                return
            }
            val writeType =
                if ((writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0 &&
                    (writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
                ) {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                }

            val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(writeChar, packet, writeType) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                writeChar.writeType = writeType
                @Suppress("DEPRECATION")
                writeChar.value = packet
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(writeChar)
            }

            if (!ok) {
                complete(false, "명령 전송 요청 실패")
            }
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                    complete(false, "기기 연결 실패")
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!finished.get()) {
                        complete(false, "연결이 끊어짐")
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    complete(false, "기기 정보 확인 실패")
                    return
                }
                val service = gatt.getService(MiniBigProtocol.SERVICE_UUID)
                if (service == null) {
                    complete(false, "지원되지 않는 기기")
                    return
                }
                writeCharRef = service.getCharacteristic(MiniBigProtocol.WRITE_CHAR_UUID)
                val notifyChar = service.getCharacteristic(MiniBigProtocol.NOTIFY_CHAR_UUID)

                if (notifyChar != null) {
                    gatt.setCharacteristicNotification(notifyChar, true)
                    val cccd = notifyChar.getDescriptor(MiniBigProtocol.CCCD_UUID)
                    if (cccd != null) {
                        val descOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            gatt.writeDescriptor(
                                cccd,
                                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            ) == BluetoothGatt.GATT_SUCCESS
                        } else {
                            @Suppress("DEPRECATION")
                            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            @Suppress("DEPRECATION")
                            gatt.writeDescriptor(cccd)
                        }
                        if (!descOk) {
                            performWrite(gatt)
                        }
                        return
                    }
                }
                performWrite(gatt)
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                performWrite(gatt)
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int
            ) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    complete(false, "명령 전송 실패")
                    return
                }
                mainHandler.postDelayed({
                    complete(true, "완료")
                }, 1200L)
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic
            ) {
                @Suppress("DEPRECATION")
                val data = characteristic.value ?: ByteArray(0)
                handleNotify(data)
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray
            ) {
                handleNotify(value)
            }

            private fun handleNotify(value: ByteArray) {
                val parsed = MiniBigProtocol.parseResponse(value)
                val bat = parsed.dps[MiniBigProtocol.DP_BATTERY]?.takeIf { it in 0..100 }
                val desc = MiniBigProtocol.describeResponse(value)
                complete(true, desc, bat)
            }
        }

        mainHandler.post {
            val gatt = remoteDevice.connectGatt(
                context,
                false,
                callback,
                BluetoothDevice.TRANSPORT_LE
            )
            gattRef.set(gatt)
            if (gatt == null) {
                complete(false, "연결 초기화 실패")
            }
        }

        latch.await(12, TimeUnit.SECONDS)

        mainHandler.post {
            gattRef.get()?.let { g ->
                try {
                    g.disconnect()
                    g.close()
                } catch (_: Exception) {
                }
            }
        }
        return resultRef.get()
    }
}
