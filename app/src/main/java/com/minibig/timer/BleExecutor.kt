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

object BleExecutor {
    data class Result(val success: Boolean, val message: String)

    @SuppressLint("MissingPermission")
    fun sendSwitchCommand(
        context: Context,
        deviceConfig: DeviceConfig,
        turnOn: Boolean,
        maxRetries: Int = 3
    ): Result {
        val packet = MiniBigProtocol.buildSwitchPacket(
            idvHex = deviceConfig.idvHex,
            turnOn = turnOn,
            isLegacy = deviceConfig.isLegacy,
            dpId = deviceConfig.dpId
        )

        var lastError = "알 수 없는 오류"
        for (attempt in 1..maxRetries) {
            val res = attemptOnce(context, deviceConfig.address, packet)
            if (res.success) {
                return res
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
        return Result(false, lastError)
    }

    @SuppressLint("MissingPermission")
    private fun attemptOnce(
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
        } catch (e: Exception) {
            return Result(false, "잘못된 MAC 주소: $address")
        }

        val latch = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val resultRef = AtomicReference(Result(false, "BLE 응답 시간 초과"))
        val gattRef = AtomicReference<BluetoothGatt?>(null)
        val mainHandler = Handler(Looper.getMainLooper())

        fun complete(success: Boolean, msg: String) {
            if (finished.compareAndSet(false, true)) {
                resultRef.set(Result(success, msg))
                latch.countDown()
            }
        }

        var writeCharRef: BluetoothGattCharacteristic? = null

        fun performWrite(gatt: BluetoothGatt) {
            val writeChar = writeCharRef
            if (writeChar == null) {
                complete(false, "Write Characteristic(2b8d0002) 없음")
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
                complete(false, "GATT 패킷 쓰기 요청 실패")
            }
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                    complete(false, "BLE 연결 실패 (status=$status)")
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    if (!finished.get()) {
                        complete(false, "전송 전 연결 끊김")
                    }
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    complete(false, "서비스 탐색 실패 (status=$status)")
                    return
                }
                val service = gatt.getService(MiniBigProtocol.SERVICE_UUID)
                if (service == null) {
                    complete(false, "MiniBig GATT 서비스(2b8d0001) 없음")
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
                    complete(false, "패킷 전송 실패 (status=$status)")
                    return
                }
                // Notify 응답(0xFD)을 최대 1.2초 기다린 뒤 없으면 전송 성공으로 마무리
                mainHandler.postDelayed({
                    complete(true, "전송 완료 [${MiniBigProtocol.toHexString(packet)}]")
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
                val desc = MiniBigProtocol.describeResponse(value)
                complete(true, "TX[${MiniBigProtocol.toHexString(packet)}] -> $desc")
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
                complete(false, "connectGatt 초기화 실패")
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
