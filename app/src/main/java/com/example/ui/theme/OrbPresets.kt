package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

@Immutable
data class OrbPreset(
    val id: String,
    val name: String,
    val orbA: Color,
    val orbB: Color,
    val orbGlow: Color,
    val accent: Color,
)

object OrbPresets {
    val all: List<OrbPreset> = listOf(
        OrbPreset("cyber_cyan", "Cyber Cyan", Color(0xFF00F0FF), Color(0xFF2563EB), Color(0xFF00E5FF), Color(0xFF00E5FF)),
        OrbPreset("platinum_core", "Platinum Core", Color(0xFFE5ECF5), Color(0xFF64748B), Color(0xFFCBD5E1), Color(0xFFDDE6F2)),
        OrbPreset("neon_violet", "Neon Violet", Color(0xFFA855F7), Color(0xFF6366F1), Color(0xFFC084FC), Color(0xFFB47BFF)),
        OrbPreset("solar_gold", "Solar Gold", Color(0xFFFACC15), Color(0xFFEA580C), Color(0xFFFBBF24), Color(0xFFFBBF24)),
        OrbPreset("crimson_pulse", "Crimson Pulse", Color(0xFFFB7185), Color(0xFFDC2626), Color(0xFFF43F5E), Color(0xFFFF4D6D)),
        OrbPreset("emerald_matrix", "Emerald Matrix", Color(0xFF34D399), Color(0xFF059669), Color(0xFF10B981), Color(0xFF2EE59D)),
        OrbPreset("cobalt_nova", "Cobalt Nova", Color(0xFF60A5FA), Color(0xFF1D4ED8), Color(0xFF3B82F6), Color(0xFF4E9BFF)),
        OrbPreset("sunset_flare", "Sunset Flare", Color(0xFFFB923C), Color(0xFFDB2777), Color(0xFFF97316), Color(0xFFFF7A3D)),
        OrbPreset("rose_quartz", "Rose Quartz", Color(0xFFF9A8D4), Color(0xFFBE185D), Color(0xFFF472B6), Color(0xFFF472B6)),
        OrbPreset("aqua_mint", "Aqua Mint", Color(0xFF5EEAD4), Color(0xFF0D9488), Color(0xFF2DD4BF), Color(0xFF2DD4BF)),
        OrbPreset("obsidian_ice", "Obsidian Ice", Color(0xFFBAE6FD), Color(0xFF334155), Color(0xFF7DD3FC), Color(0xFF8CD9FC)),
        OrbPreset("plasma_berry", "Plasma Berry", Color(0xFFF472B6), Color(0xFF7E22CE), Color(0xFFD946EF), Color(0xFFE056FD)),
        OrbPreset("lime_volt", "Lime Volt", Color(0xFFBEF264), Color(0xFF16A34A), Color(0xFF84CC16), Color(0xFFA3E635)),
        OrbPreset("amber_core", "Amber Core", Color(0xFFFCD34D), Color(0xFFD97706), Color(0xFFF59E0B), Color(0xFFF59E0B)),
        OrbPreset("ultraviolet", "Ultraviolet", Color(0xFFC084FC), Color(0xFF4C1D95), Color(0xFF9333EA), Color(0xFFA855F7)),
        OrbPreset("ruby_flame", "Ruby Flame", Color(0xFFFF6B6B), Color(0xFF9F1239), Color(0xFFE11D48), Color(0xFFFF476F)),
        OrbPreset("arctic_mist", "Arctic Mist", Color(0xFFE0F2FE), Color(0xFF0284C7), Color(0xFF38BDF8), Color(0xFF67D0FF)),
        OrbPreset("deep_lagoon", "Deep Lagoon", Color(0xFF22D3EE), Color(0xFF0F766E), Color(0xFF06B6D4), Color(0xFF0EC5DE)),
        OrbPreset("magenta_aura", "Magenta Aura", Color(0xFFFF79C6), Color(0xFFA21CAF), Color(0xFFE879F9), Color(0xFFF065D5)),
        OrbPreset("jade_orbit", "Jade Orbit", Color(0xFF6EE7B7), Color(0xFF047857), Color(0xFF10B981), Color(0xFF39D99B)),
        OrbPreset("copper_glow", "Copper Glow", Color(0xFFFDBA74), Color(0xFF9A3412), Color(0xFFEA580C), Color(0xFFF08A4B)),
        OrbPreset("indigo_pulse", "Indigo Pulse", Color(0xFF818CF8), Color(0xFF3730A3), Color(0xFF6366F1), Color(0xFF7B83FF)),
        OrbPreset("champagne", "Champagne", Color(0xFFFDE68A), Color(0xFF92400E), Color(0xFFD9B36C), Color(0xFFE9C988)),
        OrbPreset("glacier_blue", "Glacier Blue", Color(0xFF93C5FD), Color(0xFF0369A1), Color(0xFF38BDF8), Color(0xFF5FB4FF)),
        OrbPreset("cherry_mist", "Cherry Mist", Color(0xFFFDA4AF), Color(0xFFBE123C), Color(0xFFFB7185), Color(0xFFFB7185)),
        OrbPreset("synth_teal", "Synth Teal", Color(0xFF2DD4BF), Color(0xFF2563EB), Color(0xFF14B8A6), Color(0xFF2AD2C5)),
        OrbPreset("royal_dusk", "Royal Dusk", Color(0xFFA78BFA), Color(0xFFBE185D), Color(0xFF8B5CF6), Color(0xFF9D7BFF)),
        OrbPreset("eclipse_silver", "Eclipse Silver", Color(0xFFD1D5DB), Color(0xFF374151), Color(0xFF9CA3AF), Color(0xFFBFC8D6)),
    )

    val default: OrbPreset = all.firstOrNull { it.id == "solar_gold" } ?: all.first()

    fun byId(id: String): OrbPreset = all.firstOrNull { it.id == id } ?: default
}
