package com.android.liteime.typing

import kotlin.math.max
import java.util.concurrent.ConcurrentHashMap

class WeightedLexiconRepository(
    baseEntries: List<LexiconEntry>,
    seedTerms: Set<String>,
    learnedWords: Map<String, Int> = emptyMap(),
) : LexiconRepository {
    private data class IndexedEntry(
        val entry: LexiconEntry,
        val normalizedWord: String,
    )

    private data class RankedEntry(
        val entry: LexiconEntry,
        val score: Int,
        val learnedWeight: Int,
    )

    private val loweredSeedTerms = seedTerms.map { it.lowercase() }.toSet()
    private val learnedCounts = ConcurrentHashMap<String, Int>().apply {
        learnedWords.forEach { (word, count) ->
            this[word.lowercase()] = count
        }
    }
    private val entriesByPrefix: Map<String, List<IndexedEntry>>

    init {
        val merged = linkedMapOf<String, LexiconEntry>()
        baseEntries.forEach { entry ->
            val key = entry.word.lowercase()
            val learnedWeight = learnedCounts[key] ?: entry.learnedWeight
            val seeded = entry.isSeeded || key in loweredSeedTerms
            merged[key] = entry.copy(isSeeded = seeded, learnedWeight = learnedWeight)
        }
        loweredSeedTerms.forEach { term ->
            if (term !in merged) {
                merged[term] = LexiconEntry(
                    word = term,
                    digitSequence = T9Keypad.sequenceFor(term),
                    baseWeight = 1,
                    isSeeded = true,
                    learnedWeight = learnedCounts[term] ?: 0,
                )
            }
        }
        val prefixIndex = linkedMapOf<String, MutableList<IndexedEntry>>()
        merged.forEach { (normalizedWord, entry) ->
            val indexedEntry = IndexedEntry(entry = entry, normalizedWord = normalizedWord)
            for (length in 1..entry.digitSequence.length) {
                val prefix = entry.digitSequence.substring(0, length)
                prefixIndex.getOrPut(prefix) { mutableListOf() }.add(indexedEntry)
            }
        }
        entriesByPrefix = prefixIndex
    }

    override fun suggestionsForSequence(
        sequence: String,
        context: EditorContext,
        limit: Int,
    ): List<Suggestion> {
        if (sequence.isBlank() || limit <= 0) return emptyList()

        val candidates = entriesByPrefix[sequence].orEmpty()
        if (candidates.isEmpty()) return emptyList()

        val ranked = ArrayList<RankedEntry>(candidates.size)
        candidates.forEach { candidate ->
            val learnedWeight = learnedCounts[candidate.normalizedWord] ?: candidate.entry.learnedWeight
            ranked += RankedEntry(
                entry = candidate.entry,
                score = rankEntry(candidate.entry, learnedWeight = learnedWeight, typedSequence = sequence),
                learnedWeight = learnedWeight,
            )
        }
        ranked.sortByDescending { it.score }

        val result = ArrayList<Suggestion>(minOf(limit, ranked.size))
        val seenTexts = HashSet<String>(minOf(limit, ranked.size))
        ranked.forEach { candidate ->
            val text = applySentenceCase(candidate.entry.word, context)
            if (!seenTexts.add(text)) {
                return@forEach
            }
            result += Suggestion(
                text = text,
                score = candidate.score,
                isLearned = candidate.learnedWeight > 0,
                isSeeded = candidate.entry.isSeeded,
            )
            if (result.size == limit) {
                return result
            }
        }
        return result
    }

    override fun recordAcceptedWord(word: String) {
        val normalized = word.lowercase()
        learnedCounts.compute(normalized) { _, current ->
            (current ?: 0) + 1
        }
    }

    fun primeLearnedWords(words: Map<String, Int>) {
        words.forEach { (word, count) ->
            if (count <= 0) return@forEach
            learnedCounts.merge(word.lowercase(), count) { current, loaded ->
                max(current, loaded)
            }
        }
    }

    override fun customSeedTerms(): Set<String> = loweredSeedTerms

    private fun rankEntry(entry: LexiconEntry, learnedWeight: Int, typedSequence: String): Int {
        val remainingDigits = entry.digitSequence.length - typedSequence.length
        val completionBoost = when {
            remainingDigits < 0 -> -10_000
            remainingDigits == 0 -> 220
            else -> max(0, 180 - (remainingDigits - 1) * 40)
        }
        val seedBoost = if (entry.isSeeded) 120 else 0
        val learnedBoost = learnedWeight * 900
        return entry.baseWeight * 10 + completionBoost + seedBoost + learnedBoost
    }

    private fun applySentenceCase(word: String, context: EditorContext): String {
        val before = context.textBeforeCursor.trimEnd()
        val lastChar = before.lastOrNull()
        val shouldCapitalize =
            before.isEmpty() ||
                lastChar == '.' ||
                lastChar == '!' ||
                lastChar == '?' ||
                lastChar == '\n'
        return if (shouldCapitalize) {
            word.replaceFirstChar { it.titlecase() }
        } else {
            word
        }
    }
}
