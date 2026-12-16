package com.android.liteime.data

import android.content.res.AssetManager
import android.util.Log
import com.android.liteime.typing.LexiconEntry
import java.io.DataInputStream

class AssetLexiconLoader(
    private val assetManager: AssetManager,
) {
    data class AssetBundle(
        val entries: List<LexiconEntry>,
        val seedTerms: Set<String>,
    )

    fun load(): AssetBundle {
        return try {
            val entries = DataInputStream(assetManager.open("lexicon/base.lex").buffered()).use { input ->
                val count = input.readInt()
                require(count >= 0) { "negative lexicon entry count: $count" }
                buildList {
                    repeat(count) {
                        add(
                            LexiconEntry(
                                word = input.readUTF(),
                                digitSequence = input.readUTF(),
                                baseWeight = input.readInt(),
                            ),
                        )
                    }
                }
            }
            val seedTerms = assetManager.open("lexicon/custom_seed.txt").bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }.toSet()
            }
            AssetBundle(entries = entries, seedTerms = seedTerms)
        } catch (error: Exception) {
            Log.e(TAG, "Unable to load bundled lexicon assets", error)
            throw IllegalStateException("Unable to load bundled lexicon assets", error)
        }
    }

    private companion object {
        const val TAG = "AssetLexiconLoader"
    }
}

