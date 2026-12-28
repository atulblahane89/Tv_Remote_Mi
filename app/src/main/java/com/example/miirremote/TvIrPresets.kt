package com.example.miirremote

import com.example.miirremote.IrCodec.IrCode
import com.example.miirremote.IrCodec.IrProtocol

/**
 * Built-in universal TV IR preset database covering major global and Indian TV brands
 * plus common OEM/Koryo generic LED TV chassis codes for the built-in code scanner.
 */
object TvIrPresets {

    enum class TvButton(val key: String, val label: String) {
        POWER("power", "Power"),
        PLAY_PAUSE("play_pause", "Play / Pause"),
        MUTE("mute", "Mute"),
        VOL_UP("vol_up", "Volume +"),
        VOL_DOWN("vol_down", "Volume -"),
        UP("up", "Up"),
        DOWN("down", "Down"),
        LEFT("left", "Left"),
        RIGHT("right", "Right"),
        OK("ok", "OK"),
        MENU("menu", "Menu"),
        BACK("back", "Back"),
        HOME("home", "Home / Source")
    }

    data class TvIrProfile(
        val id: String,
        val brand: String,
        val name: String,
        val protocol: IrProtocol,
        val address: Int,
        val codes: Map<TvButton, Int>,
        val powerAddressOverride: Int? = null
    ) {
        fun codeFor(button: TvButton): IrCode? {
            val cmd = codes[button] ?: return null
            val addr = if (button == TvButton.POWER && powerAddressOverride != null) {
                powerAddressOverride
            } else {
                address
            }
            val repeats = when {
                protocol == IrProtocol.XIAOMI_36K && button == TvButton.POWER -> 3
                protocol == IrProtocol.XIAOMI_36K -> 2
                protocol == IrProtocol.SONY_SIRC12 || protocol == IrProtocol.SONY_SIRC15 -> 3
                else -> 1
            }
            return IrCode(protocol, addr, cmd, repeats)
        }
    }

    data class ScanCandidate(
        val label: String,
        val profile: TvIrProfile
    )

    private val GENERIC_NEC_MAP_A = mapOf(
        TvButton.POWER to 0x12,
        TvButton.MUTE to 0x09,
        TvButton.VOL_UP to 0x1A,
        TvButton.VOL_DOWN to 0x1E,
        TvButton.UP to 0x01,
        TvButton.DOWN to 0x02,
        TvButton.LEFT to 0x04,
        TvButton.RIGHT to 0x05,
        TvButton.OK to 0x03,
        TvButton.MENU to 0x08,
        TvButton.BACK to 0x06,
        TvButton.HOME to 0x0A,
        TvButton.PLAY_PAUSE to 0x43
    )

    private val GENERIC_NEC_MAP_B = mapOf(
        TvButton.POWER to 0x08,
        TvButton.MUTE to 0x09,
        TvButton.VOL_UP to 0x02,
        TvButton.VOL_DOWN to 0x03,
        TvButton.UP to 0x40,
        TvButton.DOWN to 0x41,
        TvButton.LEFT to 0x07,
        TvButton.RIGHT to 0x06,
        TvButton.OK to 0x44,
        TvButton.MENU to 0x43,
        TvButton.BACK to 0x28,
        TvButton.HOME to 0x0B,
        TvButton.PLAY_PAUSE to 0xBA
    )

    private val GENERIC_NEC_MAP_C = mapOf(
        TvButton.POWER to 0x45,
        TvButton.MUTE to 0x47,
        TvButton.VOL_UP to 0x15,
        TvButton.VOL_DOWN to 0x07,
        TvButton.UP to 0x18,
        TvButton.DOWN to 0x52,
        TvButton.LEFT to 0x08,
        TvButton.RIGHT to 0x5A,
        TvButton.OK to 0x1C,
        TvButton.MENU to 0x46,
        TvButton.BACK to 0x43,
        TvButton.HOME to 0x44,
        TvButton.PLAY_PAUSE to 0x40
    )

    val presets: List<TvIrProfile> = listOf(
        TvIrProfile(
            id = "xiaomi_36k",
            brand = "Xiaomi / Mi TV",
            name = "Mi TV Standard (Xiaomi 36 kHz)",
            protocol = IrProtocol.XIAOMI_36K,
            address = 0x86,
            powerAddressOverride = 0x3C,
            codes = mapOf(
                TvButton.POWER to 0xCC,
                TvButton.PLAY_PAUSE to 0x1A,
                TvButton.MUTE to 0xA1,
                TvButton.VOL_UP to 0x0E,
                TvButton.VOL_DOWN to 0x0F,
                TvButton.UP to 0x05,
                TvButton.DOWN to 0x06,
                TvButton.LEFT to 0x0B,
                TvButton.RIGHT to 0x0C,
                TvButton.OK to 0x0D,
                TvButton.MENU to 0x09,
                TvButton.BACK to 0x08,
                TvButton.HOME to 0x07
            )
        ),
        TvIrProfile(
            id = "nec_38k",
            brand = "Xiaomi / Mi TV",
            name = "Mi TV Alternate (NEC 38 kHz)",
            protocol = IrProtocol.NEC_38K,
            address = 0x86,
            codes = mapOf(
                TvButton.POWER to 0x01,
                TvButton.PLAY_PAUSE to 0x1A,
                TvButton.MUTE to 0xA1,
                TvButton.VOL_UP to 0x0E,
                TvButton.VOL_DOWN to 0x0F,
                TvButton.UP to 0x05,
                TvButton.DOWN to 0x06,
                TvButton.LEFT to 0x0B,
                TvButton.RIGHT to 0x0C,
                TvButton.OK to 0x0D,
                TvButton.MENU to 0x09,
                TvButton.BACK to 0x08,
                TvButton.HOME to 0x07
            )
        ),
        TvIrProfile(
            id = "lg_nec",
            brand = "LG",
            name = "LG TV (NEC 38 kHz)",
            protocol = IrProtocol.NEC_38K,
            address = 0x04,
            codes = mapOf(
                TvButton.POWER to 0x08,
                TvButton.PLAY_PAUSE to 0xBA,
                TvButton.MUTE to 0x09,
                TvButton.VOL_UP to 0x02,
                TvButton.VOL_DOWN to 0x03,
                TvButton.UP to 0x40,
                TvButton.DOWN to 0x41,
                TvButton.LEFT to 0x07,
                TvButton.RIGHT to 0x06,
                TvButton.OK to 0x44,
                TvButton.MENU to 0x43,
                TvButton.BACK to 0x28,
                TvButton.HOME to 0x7C
            )
        ),
        TvIrProfile(
            id = "samsung_32",
            brand = "Samsung",
            name = "Samsung TV (Samsung32 38 kHz)",
            protocol = IrProtocol.SAMSUNG_32,
            address = 0x0707,
            codes = mapOf(
                TvButton.POWER to 0x02,
                TvButton.PLAY_PAUSE to 0x47,
                TvButton.MUTE to 0x0F,
                TvButton.VOL_UP to 0x07,
                TvButton.VOL_DOWN to 0x0B,
                TvButton.UP to 0x60,
                TvButton.DOWN to 0x61,
                TvButton.LEFT to 0x65,
                TvButton.RIGHT to 0x62,
                TvButton.OK to 0x68,
                TvButton.MENU to 0x1A,
                TvButton.BACK to 0x58,
                TvButton.HOME to 0x79
            )
        ),
        TvIrProfile(
            id = "sony_sirc12",
            brand = "Sony",
            name = "Sony TV (SIRC 12-bit 40 kHz)",
            protocol = IrProtocol.SONY_SIRC12,
            address = 0x01,
            codes = mapOf(
                TvButton.POWER to 0x15,
                TvButton.PLAY_PAUSE to 0x32,
                TvButton.MUTE to 0x14,
                TvButton.VOL_UP to 0x12,
                TvButton.VOL_DOWN to 0x13,
                TvButton.UP to 0x74,
                TvButton.DOWN to 0x75,
                TvButton.LEFT to 0x34,
                TvButton.RIGHT to 0x33,
                TvButton.OK to 0x65,
                TvButton.MENU to 0x60,
                TvButton.BACK to 0x23,
                TvButton.HOME to 0x60
            )
        ),
        TvIrProfile(
            id = "philips_rc5",
            brand = "Philips",
            name = "Philips TV (RC5 36 kHz)",
            protocol = IrProtocol.RC5_36K,
            address = 0x00,
            codes = mapOf(
                TvButton.POWER to 0x0C,
                TvButton.PLAY_PAUSE to 0x35,
                TvButton.MUTE to 0x0D,
                TvButton.VOL_UP to 0x10,
                TvButton.VOL_DOWN to 0x11,
                TvButton.UP to 0x20,
                TvButton.DOWN to 0x21,
                TvButton.LEFT to 0x11,
                TvButton.RIGHT to 0x10,
                TvButton.OK to 0x3F,
                TvButton.MENU to 0x12,
                TvButton.BACK to 0x22,
                TvButton.HOME to 0x38
            )
        ),
        TvIrProfile(
            id = "tcl_nec",
            brand = "TCL / Thomson",
            name = "TCL / Thomson (NEC 38 kHz)",
            protocol = IrProtocol.NEC_38K,
            address = 0x00,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "hisense_nec",
            brand = "Hisense / Vu",
            name = "Hisense / Vu (NEC 38 kHz)",
            protocol = IrProtocol.NEC_38K,
            address = 0x00,
            codes = mapOf(
                TvButton.POWER to 0x0D,
                TvButton.MUTE to 0x0E,
                TvButton.VOL_UP to 0x44,
                TvButton.VOL_DOWN to 0x43,
                TvButton.UP to 0x16,
                TvButton.DOWN to 0x17,
                TvButton.LEFT to 0x19,
                TvButton.RIGHT to 0x18,
                TvButton.OK to 0x15,
                TvButton.MENU to 0x14,
                TvButton.BACK to 0x48,
                TvButton.HOME to 0x4E,
                TvButton.PLAY_PAUSE to 0x52
            )
        ),
        TvIrProfile(
            id = "haier_nec",
            brand = "Haier",
            name = "Haier TV (NEC 38 kHz)",
            protocol = IrProtocol.NEC_38K,
            address = 0xBF,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "onida_nec",
            brand = "Onida / Videocon",
            name = "Onida / Videocon (NEC 38 kHz)",
            protocol = IrProtocol.NEC_38K,
            address = 0x40,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "koryo_oem_a",
            brand = "Universal / Other LED",
            name = "Universal LED A (NEC 0x00, Pwr 0x12)",
            protocol = IrProtocol.NEC_38K,
            address = 0x00,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "koryo_oem_b",
            brand = "Universal / Other LED",
            name = "Universal LED B (NEC 0x04, Pwr 0x08)",
            protocol = IrProtocol.NEC_38K,
            address = 0x04,
            codes = GENERIC_NEC_MAP_B
        ),
        TvIrProfile(
            id = "koryo_oem_c",
            brand = "Universal / Other LED",
            name = "Universal LED C (NEC 0x00, Pwr 0x45)",
            protocol = IrProtocol.NEC_38K,
            address = 0x00,
            codes = GENERIC_NEC_MAP_C
        ),
        TvIrProfile(
            id = "koryo_ext_40bf",
            brand = "Universal / Other LED",
            name = "Universal 16-bit (NEC 0x40BF, Pwr 0x12)",
            protocol = IrProtocol.NEC_EXT_38K,
            address = 0x40BF,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "koryo_ext_00ff",
            brand = "Universal / Other LED",
            name = "Universal 16-bit (NEC 0x00FF, Pwr 0x45)",
            protocol = IrProtocol.NEC_EXT_38K,
            address = 0x00FF,
            codes = GENERIC_NEC_MAP_C
        ),
        TvIrProfile(
            id = "koryo_k32_bf00",
            brand = "Universal / Other LED",
            name = "Universal 16-bit (NEC 0xBF00, Pwr 0x12)",
            protocol = IrProtocol.NEC_EXT_38K,
            address = 0xBF00,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "koryo_k32_04fb",
            brand = "Universal / Other LED",
            name = "Universal 16-bit (NEC 0x04FB, Pwr 0x08)",
            protocol = IrProtocol.NEC_EXT_38K,
            address = 0x04FB,
            codes = GENERIC_NEC_MAP_B
        ),
        TvIrProfile(
            id = "koryo_k32_6e91",
            brand = "Universal / Other LED",
            name = "Universal MStar / V56 (NEC 0x6E91, Pwr 0x12)",
            protocol = IrProtocol.NEC_EXT_38K,
            address = 0x6E91,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "koryo_k32_c03f",
            brand = "Universal / Other LED",
            name = "Universal Alt (NEC 0xC03F, Pwr 0x08)",
            protocol = IrProtocol.NEC_EXT_38K,
            address = 0xC03F,
            codes = GENERIC_NEC_MAP_B
        ),
        TvIrProfile(
            id = "micromax_nec",
            brand = "Micromax / Kodak",
            name = "Micromax / Kodak LED (NEC 0x00, Pwr 0x12)",
            protocol = IrProtocol.NEC_38K,
            address = 0x00,
            codes = GENERIC_NEC_MAP_A
        ),
        TvIrProfile(
            id = "lloyd_nec",
            brand = "Lloyd / Croma",
            name = "Lloyd / Croma LED (NEC 0x08, Pwr 0x08)",
            protocol = IrProtocol.NEC_38K,
            address = 0x08,
            codes = GENERIC_NEC_MAP_B
        ),
        TvIrProfile(
            id = "panasonic_nec",
            brand = "Panasonic / Sansui",
            name = "Panasonic / Sansui (NEC 0x40, Pwr 0x40)",
            protocol = IrProtocol.NEC_38K,
            address = 0x40,
            codes = GENERIC_NEC_MAP_B.toMutableMap().apply { put(TvButton.POWER, 0x40) }
        ),
        TvIrProfile(
            id = "akai_tseries_nec",
            brand = "Akai / T-Series",
            name = "Akai / T-Series (NEC 0x02, Pwr 0x12)",
            protocol = IrProtocol.NEC_38K,
            address = 0x02,
            codes = GENERIC_NEC_MAP_A
        )
    )

    fun brands(): List<String> = presets.map { it.brand }.distinct()

    fun profilesForBrand(brand: String): List<TvIrProfile> =
        presets.filter { it.brand == brand }

    fun findById(id: String?): TvIrProfile =
        presets.firstOrNull { it.id == id } ?: presets.first()

    /**
     * Ordered list of scan candidates for the "Find My TV" scanner dialog.
     * Starts with popular presets, then sweeps common Koryo / generic OEM 32" LED NEC codes.
     */
    fun buildScanCandidates(): List<ScanCandidate> {
        val list = ArrayList<ScanCandidate>(40)
        // 1. All built-in brand presets first
        for (preset in presets) {
            list.add(
                ScanCandidate(
                    label = "${preset.brand} — ${preset.name}",
                    profile = preset
                )
            )
        }

        // 2. Common OEM 8-bit NEC addresses with common LED TV power commands
        val oemAddresses = listOf(0x00, 0x04, 0x08, 0x40, 0xBF, 0xBD, 0x80, 0x10, 0x20, 0x01, 0x02, 0x6E, 0xDF, 0xEF, 0xFB, 0xFD, 0xFE)
        val oemPowerCmds = listOf(0x12, 0x08, 0x40, 0x45, 0x0C, 0x10, 0x01, 0x02, 0x0D, 0x1B, 0x4D, 0x50, 0x46, 0x47, 0x44, 0x16, 0x18, 0x1A, 0x0E, 0x0F, 0x03, 0x04, 0x0A, 0x0B)
        val seenKeys = list.map { "${it.profile.protocol.key}:${it.profile.address}:${it.profile.codes[TvButton.POWER]}" }.toHashSet()

        for (addr in oemAddresses) {
            for (pwr in oemPowerCmds) {
                val key = "${IrProtocol.NEC_38K.key}:$addr:$pwr"
                if (!seenKeys.add(key)) continue
                val hexAddr = "0x%02X".format(addr)
                val hexPwr = "0x%02X".format(pwr)
                val profile = TvIrProfile(
                    id = "scan_nec_${addr}_$pwr",
                    brand = "OEM Scan",
                    name = "NEC $hexAddr · Pwr $hexPwr",
                    protocol = IrProtocol.NEC_38K,
                    address = addr,
                    codes = GENERIC_NEC_MAP_A.toMutableMap().apply {
                        put(TvButton.POWER, pwr)
                    }
                )
                list.add(ScanCandidate("OEM NEC $hexAddr (Power $hexPwr)", profile))
            }
        }

        // 3. Common 16-bit extended NEC OEM addresses (high byte sent first, matching Flipper/LIRC/Arduino)
        val extAddresses = listOf(0x00FF, 0x40BF, 0xBF00, 0x04FB, 0x20DF, 0x08F7, 0x02FD, 0x01FE, 0x07F8, 0x807F, 0x10EF, 0x4BB6, 0x6E91, 0xC03F, 0xF00F)
        for (addr in extAddresses) {
            for (pwr in listOf(0x12, 0x08, 0x40, 0x45, 0x0C, 0x02, 0x1A, 0x46, 0x47, 0x0D)) {
                val key = "${IrProtocol.NEC_EXT_38K.key}:$addr:$pwr"
                if (!seenKeys.add(key)) continue
                val hexAddr = "0x%04X".format(addr)
                val hexPwr = "0x%02X".format(pwr)
                val profile = TvIrProfile(
                    id = "scan_ext_${addr}_$pwr",
                    brand = "OEM Ext Scan",
                    name = "NEC16 $hexAddr · Pwr $hexPwr",
                    protocol = IrProtocol.NEC_EXT_38K,
                    address = addr,
                    codes = GENERIC_NEC_MAP_A.toMutableMap().apply {
                        put(TvButton.POWER, pwr)
                    }
                )
                list.add(ScanCandidate("OEM NEC16 $hexAddr (Power $hexPwr)", profile))
            }
        }

        return list
    }
}
