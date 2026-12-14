package com.cubaselive.mini.ui.studio

import androidx.compose.ui.graphics.Color
import com.cubaselive.mini.ui.theme.Studio
import com.cubaselive.mini.ui.theme.UiText

enum class SfxCategory(val title: String, val tint: Color) {
    Live(UiText.SFX_CAT_LIVE, Studio.Warning),
    Fun(UiText.SFX_CAT_FUN, Studio.Violet),
    Music(UiText.SFX_CAT_MUSIC, Studio.Accent),
}

/** A built-in pad. [slot] is the native sound slot (see SfxBank.h). */
data class SfxPad(
    val slot: Int,
    val emoji: String,
    val name: String,
    val category: SfxCategory,
)

object SfxCatalog {
    val all: List<SfxPad> = listOf(
        SfxPad(16, "😄", "Cười", SfxCategory.Live),
        SfxPad(17, "🤣", "Cười to", SfxCategory.Live),
        SfxPad(1, "🙌", "Pháo tay", SfxCategory.Live),
        SfxPad(0, "👏", "Vỗ tay", SfxCategory.Live),
        SfxPad(18, "🎉", "Hoan hô", SfxCategory.Live),
        SfxPad(19, "😮", "Ồ!", SfxCategory.Live),
        SfxPad(20, "🥺", "Tiếc quá", SfxCategory.Live),
        SfxPad(21, "👎", "Huuu", SfxCategory.Live),

        SfxPad(22, "🥁", "Ba-dum-tss", SfxCategory.Fun),
        SfxPad(23, "🎺", "Kèn buồn", SfxCategory.Fun),
        SfxPad(24, "✅", "Đúng rồi", SfxCategory.Fun),
        SfxPad(25, "❌", "Sai rồi", SfxCategory.Fun),
        SfxPad(26, "🎊", "Ta-da", SfxCategory.Fun),
        SfxPad(27, "🌈", "Trượt", SfxCategory.Fun),
        SfxPad(28, "⏳", "Hồi hộp", SfxCategory.Fun),
        SfxPad(29, "😱", "Dun dun", SfxCategory.Fun),
        SfxPad(30, "🚨", "Còi hụ", SfxCategory.Fun),
        SfxPad(31, "🦘", "Boing", SfxCategory.Fun),

        SfxPad(2, "🥁", "Trống", SfxCategory.Music),
        SfxPad(3, "🪘", "Snare", SfxCategory.Music),
        SfxPad(4, "📯", "Còi hơi", SfxCategory.Music),
        SfxPad(5, "🎶", "Còi", SfxCategory.Music),
        SfxPad(6, "🔔", "Chuông", SfxCategory.Music),
        SfxPad(7, "⚡", "Laser", SfxCategory.Music),
    )

    private val bySlot: Map<Int, SfxPad> = all.associateBy { it.slot }

    /** Pads on the main screen, in the order a streamer reaches for them. */
    val quick: List<SfxPad> = listOf(16, 17, 1, 18, 19, 22, 24, 25, 23, 20, 26, 21).mapNotNull { bySlot[it] }

    /** The few pads that stay on the full-screen video. */
    val fullscreen: List<SfxPad> = listOf(16, 17, 1, 18, 22).mapNotNull { bySlot[it] }

    fun inCategory(category: SfxCategory): List<SfxPad> = all.filter { it.category == category }
}
