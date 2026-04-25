package com.android.liteime.data

import com.android.liteime.input.DefaultKeymaps
import com.android.liteime.input.GestureType
import com.android.liteime.input.HardwareTrigger
import com.android.liteime.input.ImeAction
import com.android.liteime.input.KeyBinding
import com.android.liteime.input.KeymapProfile
import org.json.JSONArray
import org.json.JSONObject

object KeymapProfileCodec {
    private const val CURRENT_VERSION = 1

    fun serialize(profile: KeymapProfile): String {
        val bindings = JSONArray()
        profile.bindings.forEach { binding ->
            bindings.put(
                JSONObject()
                    .put("action", binding.action.name)
                    .put("keyCode", binding.trigger.keyCode)
                    .put("gestureType", binding.trigger.gestureType.name),
            )
        }
        return JSONObject()
            .put("version", CURRENT_VERSION)
            .put("name", profile.name)
            .put("bindings", bindings)
            .toString()
    }

    fun deserialize(raw: String): KeymapProfile =
        runCatching {
            deserializeJson(raw)
        }.getOrElse {
            deserializeLegacy(raw)
        }

    private fun deserializeJson(raw: String): KeymapProfile {
        val json = JSONObject(raw)
        val name = json.optString("name").takeIf { it.isNotBlank() }
            ?: DefaultKeymaps.factoryDefault().name
        val bindingItems = json.optJSONArray("bindings") ?: JSONArray()
        val bindings = buildList {
            for (index in 0 until bindingItems.length()) {
                val item = bindingItems.optJSONObject(index) ?: continue
                val binding = parseBinding(
                    actionName = item.optString("action"),
                    keyCodeText = item.optString("keyCode"),
                    gestureName = item.optString("gestureType"),
                )
                if (binding != null) {
                    add(binding)
                }
            }
        }
        return if (bindings.isEmpty()) DefaultKeymaps.factoryDefault() else KeymapProfile(name, bindings)
    }

    private fun deserializeLegacy(raw: String): KeymapProfile {
        val lines = raw.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return DefaultKeymaps.factoryDefault()

        val name = lines.first()
        val bindings = lines.drop(1).mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size != 3) return@mapNotNull null
            parseBinding(
                actionName = parts[0],
                keyCodeText = parts[1],
                gestureName = parts[2],
            )
        }

        return if (bindings.isEmpty()) DefaultKeymaps.factoryDefault() else KeymapProfile(name, bindings)
    }

    private fun parseBinding(
        actionName: String,
        keyCodeText: String,
        gestureName: String,
    ): KeyBinding? =
        runCatching {
            KeyBinding(
                action = ImeAction.valueOf(actionName),
                trigger = HardwareTrigger(
                    keyCode = keyCodeText.toInt(),
                    gestureType = GestureType.valueOf(gestureName),
                ),
            )
        }.getOrNull()
}
