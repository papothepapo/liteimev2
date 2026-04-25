package com.android.liteime.data

import android.content.res.AssetManager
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
        val entries = runCatching {
            DataInputStream(assetManager.open("lexicon/base.lex").buffered()).use { input ->
                buildList {
                    repeat(input.readInt()) {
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
        }.getOrDefault(emptyList())
        val seedTerms = runCatching {
            assetManager.open("lexicon/custom_seed.txt").bufferedReader().useLines { lines ->
                lines.map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("#") }.toSet()
            }
        }.getOrDefault(emptySet())
        return AssetBundle(entries = entries, seedTerms = seedTerms)
    }
}
