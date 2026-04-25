package com.android.liteime.ime

sealed class PanelMode(
    open val items: List<PanelItem>,
    open val selectedIndex: Int,
) {
    data object None : PanelMode(emptyList(), 0)

    data class Symbols(
        override val items: List<PanelItem>,
        override val selectedIndex: Int = 0,
    ) : PanelMode(items, selectedIndex)

    data class Emoji(
        override val items: List<PanelItem>,
        override val selectedIndex: Int = 0,
    ) : PanelMode(items, selectedIndex)
}
