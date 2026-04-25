package com.android.liteime.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiCatalogTest {
    @Test
    fun fallsBackToThirtyDefaultEmoji() {
        val panel = EmojiCatalog.emojiPanel(emptyList())

        assertEquals(30, panel.size)
        assertEquals("😂", panel.first().value)
        assertEquals("☎️", panel.last().value)
    }

    @Test
    fun keepsRecentEmojiAheadOfDefaultsWithoutDuplicates() {
        val panel = EmojiCatalog.emojiPanel(listOf("🥹", "😂", "🔥"))

        assertEquals("🥹", panel.first().value)
        assertEquals("😂", panel[1].value)
        assertEquals("🔥", panel[2].value)
        assertEquals(30, panel.distinctBy { it.value }.size)
        assertTrue(panel.any { it.value == "❤️" })
    }
}
