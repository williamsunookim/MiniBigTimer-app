package com.minibig.timer

import android.util.SparseArray
import java.util.UUID

object MiniBigProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("2b8d0001-6828-46af-98aa-557761b15400")
    val WRITE_CHAR_UUID: UUID = UUID.fromString("2b8d0002-6828-46af-98aa-557761b15400")
    val NOTIFY_CHAR_UUID: UUID = UUID.fromString("2b8d0003-6828-46af-98aa-557761b15400")
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private const val PASS_KEY_0 = 0x66
    private const val PASS_KEY_1 = 0x39

    const val METHOD_LEGACY_ACTION: Byte = 0x02
    const val METHOD_MODERN_PUB_DPS: Byte = 0x2A

    const val STATUS_SUCCESS = 0xFD
    const val STATUS_BUSY = 0xFE

    data class AdvInfo(
        val idvHex: String,
        val isLegacy: Boolean,
        val isHubMini: Boolean,
        val rev: Int,
        val fv: Int,
        val dType: Int
    )

    /**
     * BLE Advertisement Manufacturer Specific Data(0xFF) 파싱.
     * Android의 SparseArray는 2바이트 Company ID를 key로 분리하므로
     * [companyId_lo, companyId_hi] + payload 형태로 원본 오프셋을 복원합니다.
     */
    fun parseAdvertisement(
        localName: String?,
        manufacturerData: SparseArray<ByteArray>?
    ): AdvInfo {
        var idvHex = "0000"
        var rev = 0
        var fv = 0
        var dType = 0

        if (manufacturerData != null && manufacturerData.size() > 0) {
            val companyId = manufacturerData.keyAt(0)
            val payload = manufacturerData.valueAt(0)
            val raw = ByteArray(payload.size + 2)
            raw[0] = (companyId and 0xFF).toByte()
            raw[1] = ((companyId shr 8) and 0xFF).toByte()
            System.arraycopy(payload, 0, raw, 2, payload.size)

            if (raw.size >= 3) {
                val flags = raw[2].toInt() and 0xFF
                fv = (flags shr 1) and 0x1F
                rev = (flags shr 6) and 0x03
            }
            if (raw.size >= 11) {
                val b9 = raw[9].toInt() and 0xFF
                val b10 = raw[10].toInt() and 0xFF
                idvHex = String.format("%02X%02X", b9, b10)
            }
            if (raw.size >= 14) {
                dType = raw[13].toInt() and 0xFF
            }
        }

        if (localName != null && localName.lowercase().contains("clpm")) {
            dType = 1
        }

        val isLegacy = (dType == 1) && (
            rev == 0 ||
                (rev == 1 && fv <= 9) ||
                (rev == 2 && fv <= 5) ||
                (rev == 3 && fv <= 5)
            )
        val isHubMini = (dType == 2)

        return AdvInfo(
            idvHex = idvHex,
            isLegacy = isLegacy,
            isHubMini = isHubMini,
            rev = rev,
            fv = fv,
            dType = dType
        )
    }

    fun computeEncryptedHeader(idvHex: String): ByteArray {
        val clean = idvHex.trim().uppercase().padStart(4, '0').take(4)
        val b0 = clean.substring(0, 2).toIntOrNull(16) ?: 0
        val b1 = clean.substring(2, 4).toIntOrNull(16) ?: 0
        return byteArrayOf(
            (b0 xor PASS_KEY_0).toByte(),
            (b1 xor PASS_KEY_1).toByte()
        )
    }

    /**
     * Modern PushMini / SwitchMini ON/OFF 패킷 생성
     * 예: IDV=AFEA, ON -> 2A C9 D3 00 00 01
     */
    fun buildSwitchPacket(
        idvHex: String,
        turnOn: Boolean,
        isLegacy: Boolean,
        dpId: Int = 0
    ): ByteArray {
        val header = computeEncryptedHeader(idvHex)
        return if (isLegacy) {
            byteArrayOf(
                METHOD_LEGACY_ACTION,
                header[0],
                header[1],
                if (turnOn) 0x01.toByte() else 0x00.toByte()
            )
        } else {
            byteArrayOf(
                METHOD_MODERN_PUB_DPS,
                header[0],
                header[1],
                (dpId and 0xFF).toByte(),
                0x00.toByte(),
                if (turnOn) 0x01.toByte() else 0x00.toByte()
            )
        }
    }

    fun toHexString(bytes: ByteArray): String =
        bytes.joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) }

    fun describeResponse(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "빈 응답"
        val code = bytes[0].toInt() and 0xFF
        val label = when (code) {
            STATUS_SUCCESS -> "성공 (0xFD)"
            STATUS_BUSY -> "기기 사용 중 (0xFE)"
            else -> String.format("응답 0x%02X", code)
        }
        return "$label [${toHexString(bytes)}]"
    }
}
