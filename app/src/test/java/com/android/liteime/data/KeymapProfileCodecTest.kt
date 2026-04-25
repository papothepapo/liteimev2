package com.android.liteime.data

import com.android.liteime.input.DefaultKeymaps
import com.android.liteime.input.GestureType
import com.android.liteime.input.HardwareTrigger
import com.android.liteime.input.ImeAction
import com.android.liteime.input.KeyBinding
import com.android.liteime.input.KeyCodes
import com.android.liteime.input.KeymapProfile
import kotlin.test.Test
import kotlin.test.assertEquals

class KeymapProfileCodecTest {
    @Test
    fun roundTripsJsonKeymap() {
        val profile = KeymapProfile(
            name = "Test profile",
            bindings = listOf(
                KeyBinding(
                    action = ImeAction.CYCLE_MODE,
                    trigger = HardwareTrigger(KeyCodes.POUND, GestureType.PRESS),
                ),
            ),
        )

        val decoded = KeymapProfileCodec.deserialize(KeymapProfileCodec.serialize(profile))

        assertEquals(profile, decoded)
    }

    @Test
    fun readsLegacyPipeDelimitedKeymap() {
        val decoded = KeymapProfileCodec.deserialize(
            """
            Legacy
            CYCLE_MODE|18|PRESS
            BACKSPACE|67|PRESS
            """.trimIndent(),
        )

        assertEquals("Legacy", decoded.name)
        assertEquals(2, decoded.bindings.size)
        assertEquals(ImeAction.CYCLE_MODE, decoded.bindings.first().action)
    }

    @Test
    fun fallsBackToDefaultWhenNoBindingsSurvive() {
        val decoded = KeymapProfileCodec.deserialize("""{"version":1,"name":"Broken","bindings":[]}""")

        assertEquals(DefaultKeymaps.factoryDefault(), decoded)
    }
}
