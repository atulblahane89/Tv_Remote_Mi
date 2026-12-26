package com.example.miirremote

/**
 * Multi-protocol infrared pulse encoder for Android's [android.hardware.ConsumerIrManager].
 *
 * Supports the major TV IR protocols:
 * - Xiaomi RC-MM variant (36 kHz)
 * - NEC standard 8-bit address (38 kHz) — covers LG, Koryo, TCL, Hisense, Haier, Vu, Onida, etc.
 * - NEC extended 16-bit address (38 kHz) — covers generic OEM / Chinese LED TV boards
 * - Samsung32 (38 kHz)
 * - Sony SIRC 12-bit & 15-bit (40 kHz)
 * - Philips RC5 (36 kHz, Manchester encoding with toggle bit)
 */
object IrCodec {

    enum class IrProtocol(
        val key: String,
        val displayName: String,
        val carrierHz: Int
    ) {
        XIAOMI_36K("xiaomi_36k", "Xiaomi 36 kHz", 36000),
        NEC_38K("nec_38k", "NEC 38 kHz", 38000),
        NEC_EXT_38K("nec_ext_38k", "NEC Ext 16-bit (38 kHz)", 38000),
        SAMSUNG_32("samsung_32", "Samsung32 (38 kHz)", 38000),
        SONY_SIRC12("sony_sirc12", "Sony SIRC 12-bit (40 kHz)", 40000),
        SONY_SIRC15("sony_sirc15", "Sony SIRC 15-bit (40 kHz)", 40000),
        RC5_36K("rc5_36k", "Philips RC5 (36 kHz)", 36000);

        companion object {
            fun fromKey(key: String?): IrProtocol =
                entries.firstOrNull { it.key == key } ?: NEC_38K
        }
    }

    data class IrCode(
        val protocol: IrProtocol,
        val address: Int,
        val command: Int,
        val repeats: Int = 1
    )

    private const val XIAOMI_TIME_UNIT_US = 290
    private const val RC5_HALF_BIT_US = 889

    fun encode(code: IrCode, rc5Toggle: Boolean = false): IntArray {
        return when (code.protocol) {
            IrProtocol.XIAOMI_36K -> encodeXiaomi(code.address, code.command, code.repeats.coerceAtLeast(2))
            IrProtocol.NEC_38K -> encodeNecStandard(code.address, code.command, code.repeats.coerceAtLeast(1))
            IrProtocol.NEC_EXT_38K -> encodeNecExtended(code.address, code.command, code.repeats.coerceAtLeast(1))
            IrProtocol.SAMSUNG_32 -> encodeSamsung32(code.address, code.command, code.repeats.coerceAtLeast(1))
            IrProtocol.SONY_SIRC12 -> encodeSonySirc(code.address, code.command, addressBits = 5, repeats = code.repeats.coerceAtLeast(3))
            IrProtocol.SONY_SIRC15 -> encodeSonySirc(code.address, code.command, addressBits = 8, repeats = code.repeats.coerceAtLeast(3))
            IrProtocol.RC5_36K -> encodeRc5(code.address, code.command, rc5Toggle, code.repeats.coerceAtLeast(2))
        }
    }

    private fun encodeNecStandard(address: Int, command: Int, repeats: Int): IntArray {
        val count = repeats.coerceAtLeast(2)
        val pulses = ArrayList<Int>(count * 68)
        repeat(count) {
            pulses.add(9000)
            pulses.add(4500)
            appendLsbByte(pulses, address and 0xFF, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            appendLsbByte(pulses, address.inv() and 0xFF, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            appendLsbByte(pulses, command and 0xFF, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            appendLsbByte(pulses, command.inv() and 0xFF, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            pulses.add(562)
            pulses.add(40000)
        }
        return pulses.toIntArray()
    }

    private fun encodeNecExtended(address16: Int, command: Int, repeats: Int): IntArray {
        val count = repeats.coerceAtLeast(2)
        val pulses = ArrayList<Int>(count * 68)
        // Standard NEC 16-bit notation (e.g. 0x40BF, 0x00FF, 0x20DF) sends high byte first, then low byte.
        val addrFirst = (address16 shr 8) and 0xFF
        val addrSecond = address16 and 0xFF
        repeat(count) {
            pulses.add(9000)
            pulses.add(4500)
            appendLsbByte(pulses, addrFirst, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            appendLsbByte(pulses, addrSecond, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            appendLsbByte(pulses, command and 0xFF, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            appendLsbByte(pulses, command.inv() and 0xFF, markUs = 562, zeroSpaceUs = 562, oneSpaceUs = 1687)
            pulses.add(562)
            pulses.add(40000)
        }
        return pulses.toIntArray()
    }

    private fun encodeSamsung32(address16: Int, command: Int, repeats: Int): IntArray {
        val pulses = ArrayList<Int>(repeats * 68)
        val addrLow = address16 and 0xFF
        val addrHigh = (address16 shr 8) and 0xFF
        repeat(repeats) {
            pulses.add(4500)
            pulses.add(4500)
            appendLsbByte(pulses, addrLow, markUs = 560, zeroSpaceUs = 560, oneSpaceUs = 1690)
            appendLsbByte(pulses, addrHigh, markUs = 560, zeroSpaceUs = 560, oneSpaceUs = 1690)
            appendLsbByte(pulses, command and 0xFF, markUs = 560, zeroSpaceUs = 560, oneSpaceUs = 1690)
            appendLsbByte(pulses, command.inv() and 0xFF, markUs = 560, zeroSpaceUs = 560, oneSpaceUs = 1690)
            pulses.add(560)
            pulses.add(47000)
        }
        return pulses.toIntArray()
    }

    private fun encodeSonySirc(address: Int, command: Int, addressBits: Int, repeats: Int): IntArray {
        val pulses = ArrayList<Int>(repeats * (2 + (7 + addressBits) * 2))
        repeat(repeats) {
            val frameStartCount = pulses.size
            // Header mark 2400 us, space 600 us
            pulses.add(2400)
            pulses.add(600)
            var frameDurationUs = 3000

            // 7-bit command, LSB first
            for (bit in 0 until 7) {
                val mark = if (((command shr bit) and 1) == 1) 1200 else 600
                pulses.add(mark)
                pulses.add(600)
                frameDurationUs += mark + 600
            }
            // 5-bit or 8-bit address, LSB first
            for (bit in 0 until addressBits) {
                val mark = if (((address shr bit) and 1) == 1) 1200 else 600
                pulses.add(mark)
                pulses.add(600)
                frameDurationUs += mark + 600
            }

            // Sony SIRC frames repeat every ~45 ms
            val gapUs = (45000 - frameDurationUs).coerceAtLeast(10000)
            if (pulses.size > frameStartCount) {
                pulses[pulses.lastIndex] = gapUs
            }
        }
        return pulses.toIntArray()
    }

    private fun encodeRc5(address: Int, command: Int, toggle: Boolean, repeats: Int): IntArray {
        val fieldBit = if ((command and 0x40) == 0) 1 else 0
        val toggleBit = if (toggle) 1 else 0
        val addr = address and 0x1F
        val cmd = command and 0x3F
        val frame = (1 shl 13) or (fieldBit shl 12) or (toggleBit shl 11) or (addr shl 6) or cmd

        val pulses = ArrayList<Int>(repeats * 32)
        repeat(repeats) {
            val framePulses = ArrayList<Int>(32)
            fun emitHalf(isMark: Boolean) {
                if (framePulses.isEmpty()) {
                    if (isMark) framePulses.add(RC5_HALF_BIT_US)
                } else {
                    val lastWasMark = (framePulses.size % 2) == 1
                    if (lastWasMark == isMark) {
                        framePulses[framePulses.lastIndex] += RC5_HALF_BIT_US
                    } else {
                        framePulses.add(RC5_HALF_BIT_US)
                    }
                }
            }

            // 14 bits, MSB first; RC5 Manchester: 1 = space->mark, 0 = mark->space
            for (bitIndex in 13 downTo 0) {
                val bit = (frame shr bitIndex) and 1
                if (bit == 1) {
                    emitHalf(isMark = false)
                    emitHalf(isMark = true)
                } else {
                    emitHalf(isMark = true)
                    emitHalf(isMark = false)
                }
            }

            // Ensure even length (ending with trailing space gap)
            if ((framePulses.size % 2) == 1) {
                framePulses.add(89000)
            } else if (framePulses.isNotEmpty()) {
                framePulses[framePulses.lastIndex] += 89000
            }
            pulses.addAll(framePulses)
        }
        return pulses.toIntArray()
    }

    private fun encodeXiaomi(device: Int, function: Int, repeats: Int): IntArray {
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

    private fun appendLsbByte(
        pulses: MutableList<Int>,
        value: Int,
        markUs: Int,
        zeroSpaceUs: Int,
        oneSpaceUs: Int
    ) {
        for (bit in 0 until 8) {
            pulses.add(markUs)
            pulses.add(if (((value shr bit) and 1) == 1) oneSpaceUs else zeroSpaceUs)
        }
    }
}
