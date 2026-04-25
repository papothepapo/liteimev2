package com.android.liteime.typing

enum class InputMode(val label: String) {
    PREDICTIVE_EN("Predictive"),
    MULTITAP_UPPER("ABC"),
    MULTITAP_LOWER("abc"),
    NUMERIC("123"),
    ;

    fun next(): InputMode = when (this) {
        PREDICTIVE_EN -> MULTITAP_UPPER
        MULTITAP_UPPER -> MULTITAP_LOWER
        MULTITAP_LOWER -> NUMERIC
        NUMERIC -> PREDICTIVE_EN
    }
}

