package com.mygymapp.data.scale

import java.util.UUID

/**
 * VitaFit VT701 speaks the VTrump "SenHe" scale protocol (bundled in the
 * VitaFit app as vtble-scale-sdk-android-v4.2.6, class VTDeviceScaleSenhe).
 * Reverse-engineered by decompiling the VitaFit APK and cross-checking
 * against real device captures — see docs/POLAR.md-style notes in this
 * package for context. Not derived from any GPL/proprietary source; only
 * the wire format (a fact, not copyrightable expression) is reproduced.
 */
object VtrumpSenheProtocol {
    val SERVICE_UUID: UUID = UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb")
    val NOTIFY_CHARACTERISTIC_UUID: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
    val WRITE_CHARACTERISTIC_UUID: UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")
    val CLIENT_CHARACTERISTIC_CONFIG_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private const val HEADER: Byte = 0x5A
    private const val CMD_WEIGHT: Int = 0x10
    private const val CMD_BODY_COMPOSITION: Int = 0x11

    /** Sentinels the scale sends in the impedance field when no valid BIA reading exists. */
    private const val IMPEDANCE_SENTINEL_NONE_1 = 0xFFFF
    private const val IMPEDANCE_SENTINEL_NONE_2 = 0x55AA

    /**
     * Parses a raw notify payload from the fff1 characteristic.
     *
     * Common frame shape: [0]=0x5a header, [1]=length, [2]=deviceType,
     * [3]=command, [4]=status/type byte (weight-lock flag for CMD_WEIGHT,
     * differs by command), trailing byte=0xaa.
     *
     * CMD_WEIGHT (0x10): [7] low nibble=unit, high nibble=decimal accuracy;
     * [8:10]=weight as big-endian uint16, divided by 10^accuracy **in the frame's
     * display unit, converted to kg** (see [DisplayUnit.toKg]).
     * weightStable is true when [4]==3 (locked/settled reading).
     *
     * CMD_BODY_COMPOSITION (0x11): [9:11]=impedance as big-endian uint16,
     * sentinel 0xffff/0x55aa means "no valid BIA contact yet".
     */
    fun parse(payload: ByteArray): ScaleReading? {
        if (payload.isEmpty() || payload[0] != HEADER) return null
        if (payload.size < 5) return null
        val command = payload[3].toInt() and 0xFF

        return when (command) {
            CMD_WEIGHT -> parseWeight(payload)
            CMD_BODY_COMPOSITION -> parseBodyComposition(payload)
            else -> null
        }
    }

    private fun parseWeight(payload: ByteArray): ScaleReading? {
        if (payload.size < 10) return null
        val weightType = payload[4].toInt() and 0xFF
        val accuracyRaw = (payload[7].toInt() and 0xFF) shr 4
        val unitCode = payload[7].toInt() and 0x0F
        val weightRaw = ((payload[8].toInt() and 0xFF) shl 8) or (payload[9].toInt() and 0xFF)
        val unit = DisplayUnit.fromCode(unitCode) ?: return null
        // The raw value is expressed in the frame's display unit — convert to kg, since
        // every downstream consumer (ScaleReading.weightKg, UserProfile.weightKg, Keytel
        // calories) assumes kilograms. Saving an lb reading raw used to 2.2x the weight.
        val weightKg = unit.toKg(weightRaw / Math.pow(10.0, accuracyRaw.toDouble()))
        return ScaleReading(
            weightKg = weightKg,
            weightStable = weightType == 3,
            impedanceOhm = null,
            displayUnit = unit,
        )
    }

    private fun parseBodyComposition(payload: ByteArray): ScaleReading? {
        if (payload.size < 11) return null
        val impedanceRaw = ((payload[9].toInt() and 0xFF) shl 8) or (payload[10].toInt() and 0xFF)
        val impedance = if (impedanceRaw == IMPEDANCE_SENTINEL_NONE_1 || impedanceRaw == IMPEDANCE_SENTINEL_NONE_2) {
            null
        } else {
            impedanceRaw
        }
        return ScaleReading(
            weightKg = null,
            // No stability claim on a composition frame: stability belongs to the weight
            // frame's lock flag (weightType == 3). (Previously hardcoded true, inert —
            // the merge in BleScaleManager only reads weightStable off weight frames —
            // but semantically false.)
            weightStable = false,
            impedanceOhm = impedance,
            displayUnit = null,
        )
    }
}

enum class DisplayUnit {
    KG,
    LB,
    JIN,
    STONE,
    ;

    companion object {
        fun fromCode(code: Int): DisplayUnit? = when (code) {
            0 -> JIN
            1 -> KG
            2 -> LB
            3 -> STONE
            else -> null
        }
    }

    /** Converts a value expressed in this unit to kilograms. */
    fun toKg(value: Double): Double = when (this) {
        KG -> value
        LB -> value * 0.45359237
        JIN -> value * 0.5
        STONE -> value * 6.35029318
    }
}

data class ScaleReading(
    val weightKg: Double?,
    val weightStable: Boolean,
    val impedanceOhm: Int?,
    val displayUnit: DisplayUnit?,
)
