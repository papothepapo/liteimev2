package com.android.liteime.ime

object EmojiCatalog {
    private val curatedEntries: List<PanelItem> = listOf(
        "😂", "❤️", "🤣", "👍", "😭", "🙏", "😘", "🥰", "😍", "😊",
        "🎉", "😅", "😁", "🔥", "✨", "😉", "😎", "👏", "🙌", "🤔",
        "😴", "🥺", "😡", "🤷", "😬", "👌", "💯", "🙈", "🎶", "☎️",
    ).map { emoji ->
        PanelItem(label = emoji, value = emoji)
    }

    private val defaultEmojiEntries: List<PanelItem> = listOf(
        PanelItem(label = "🙂", value = "🙂"),
        PanelItem(label = "😄", value = "😄"),
        PanelItem(label = "🤝", value = "🤝"),
        PanelItem(label = "✅", value = "✅"),
        PanelItem(label = "⭐", value = "⭐"),
        PanelItem(label = "☕", value = "☕"),
    )

    private val emojiByValue: Map<String, PanelItem> =
        (curatedEntries + defaultEmojiEntries).associateBy { it.value }

    val symbols: List<PanelItem> = listOf(
        ".", ",", "?", "!", "'", "\"", ":", ";",
        "@", "#", "&", "-", "_", "/", "\\", "(",
        ")", "[", "]", "+", "*", "%", "=", "$",
    ).map { symbol -> PanelItem(label = symbol, value = symbol) }

    fun emojiPanel(recents: List<String>, limit: Int = 30): List<PanelItem> =
        (recents.map { emojiByValue[it] ?: PanelItem(label = it, value = it) } + curatedEntries)
            .distinctBy { it.value }
            .take(limit)
}
