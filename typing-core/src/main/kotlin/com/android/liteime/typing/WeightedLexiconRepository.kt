package com.android.liteime.typing

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

class WeightedLexiconRepository(
    baseEntries: List<LexiconEntry>,
    seedTerms: Set<String>,
    learnedWords: Map<String, Int> = emptyMap(),
) : LexiconRepository {
    private companion object {
        const val MAX_PREFIX_CANDIDATES = 256
        const val EXACT_LENGTH_BOOST = 1_000_000
        const val SEED_BOOST = 100_000
        const val LEARNED_BOOST = 120_000
        val WORD_PATTERN = Regex("[a-z]+(?:'[a-z]+)*")
    }

    private data class IndexedEntry(
        val entry: LexiconEntry,
        val normalizedWord: String,
    )

    private data class RankedEntry(
        val entry: LexiconEntry,
        val normalizedWord: String,
        val score: Int,
        val learnedWeight: Int,
    )

    private data class QueryKey(
        val sequence: String,
        val contextTail: Char?,
        val limit: Int,
    )

    private val loweredSeedTerms = seedTerms.mapNotNull(::normalizeWord).toSet()
    private val learnedCounts = ConcurrentHashMap<String, Int>().apply {
        learnedWords.forEach { (word, count) ->
            normalizeWord(word)?.let { normalized ->
                if (count > 0) put(normalized, count)
            }
        }
    }
    private val allEntriesByWord = ConcurrentHashMap<String, IndexedEntry>()
    private val entriesByPrefix: Map<String, List<IndexedEntry>>
    private val learnedEntriesByPrefix = ConcurrentHashMap<String, ConcurrentHashMap<String, IndexedEntry>>()
    private val cacheLock = Any()
    private var cachedQuery: QueryKey? = null
    private var cachedSuggestions: List<Suggestion> = emptyList()

    init {
        val merged = linkedMapOf<String, LexiconEntry>()
        baseEntries.forEach { entry ->
            val key = normalizeWord(entry.word) ?: return@forEach
            val sequence = entry.digitSequence.filter { it in '2'..'9' }
                .ifBlank { T9Keypad.sequenceFor(key) }
            if (sequence.isBlank()) return@forEach
            val learnedWeight = learnedCounts[key] ?: entry.learnedWeight
            val seeded = entry.isSeeded || key in loweredSeedTerms
            merged[key] = entry.copy(
                word = key,
                digitSequence = sequence,
                isSeeded = seeded,
                learnedWeight = learnedWeight,
            )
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
        learnedCounts.keys.forEach { word ->
            if (word !in merged) {
                merged[word] = LexiconEntry(
                    word = word,
                    digitSequence = T9Keypad.sequenceFor(word),
                    baseWeight = 1,
                    learnedWeight = learnedCounts[word] ?: 0,
                )
            }
        }

        allEntriesByWord.putAll(merged.mapValues { (word, entry) ->
            IndexedEntry(entry = entry, normalizedWord = word)
        })

        val prefixIndex = linkedMapOf<String, MutableList<IndexedEntry>>()
        allEntriesByWord.values.forEach { indexedEntry ->
            for (length in 1..indexedEntry.entry.digitSequence.length) {
                val prefix = indexedEntry.entry.digitSequence.substring(0, length)
                prefixIndex.getOrPut(prefix) { mutableListOf() }.add(indexedEntry)
            }
        }
        entriesByPrefix = prefixIndex.mapValues { (_, candidates) -> capCandidates(candidates) }
        learnedCounts.keys.forEach(::ensureLearnedVisibility)
    }

    override fun suggestionsForSequence(
        sequence: String,
        context: EditorContext,
        limit: Int,
    ): List<Suggestion> {
        val normalizedSequence = sequence.trim()
        if (normalizedSequence.isBlank() || limit <= 0) return emptyList()

        val key = QueryKey(
            sequence = normalizedSequence,
            contextTail = context.textBeforeCursor.trimEnd().lastOrNull(),
            limit = limit,
        )
        synchronized(cacheLock) {
            if (key == cachedQuery) return cachedSuggestions
        }

        val candidates = (entriesByPrefix[normalizedSequence].orEmpty() +
            learnedEntriesByPrefix[normalizedSequence].orEmpty().values)
            .distinctBy { it.normalizedWord }
        if (candidates.isEmpty()) {
            cache(key, emptyList())
            return emptyList()
        }

        val ranked = candidates.map { candidate ->
            val learnedWeight = learnedCounts[candidate.normalizedWord] ?: candidate.entry.learnedWeight
            RankedEntry(
                entry = candidate.entry,
                normalizedWord = candidate.normalizedWord,
                score = rankEntry(candidate.entry, learnedWeight, normalizedSequence),
                learnedWeight = learnedWeight,
            )
        }.sortedWith(
            compareByDescending<RankedEntry> { it.score }
                .thenByDescending { it.entry.baseWeight }
                .thenBy { it.entry.digitSequence.length }
                .thenBy { it.normalizedWord },
        )

        val result = ArrayList<Suggestion>(minOf(limit, ranked.size))
        val seenTexts = HashSet<String>(minOf(limit, ranked.size))
        for (candidate in ranked) {
            val text = applySentenceCase(candidate.entry.word, context)
            if (!seenTexts.add(text)) continue
            result += Suggestion(
                text = text,
                score = candidate.score,
                isLearned = candidate.learnedWeight > 0,
                isSeeded = candidate.entry.isSeeded,
            )
            if (result.size == limit) break
        }
        val immutableResult = result.toList()
        cache(key, immutableResult)
        return immutableResult
    }

    override fun recordAcceptedWord(word: String) {
        val normalized = normalizeWord(word) ?: return
        learnedCounts.merge(normalized, 1) { current, increment -> current + increment }
        allEntriesByWord.computeIfAbsent(normalized) {
            IndexedEntry(
                entry = LexiconEntry(
                    word = normalized,
                    digitSequence = T9Keypad.sequenceFor(normalized),
                    baseWeight = 1,
                    learnedWeight = learnedCounts[normalized] ?: 1,
                ),
                normalizedWord = normalized,
            )
        }
        ensureLearnedVisibility(normalized)
        invalidateCache()
    }

    fun primeLearnedWords(words: Map<String, Int>) {
        words.forEach { (word, count) ->
            val normalized = normalizeWord(word) ?: return@forEach
            if (count <= 0) return@forEach
            learnedCounts.merge(normalized, count) { current, loaded -> max(current, loaded) }
            allEntriesByWord.computeIfAbsent(normalized) {
                IndexedEntry(
                    entry = LexiconEntry(
                        word = normalized,
                        digitSequence = T9Keypad.sequenceFor(normalized),
                        baseWeight = 1,
                        learnedWeight = count,
                    ),
                    normalizedWord = normalized,
                )
            }
            ensureLearnedVisibility(normalized)
        }
        invalidateCache()
    }

    override fun customSeedTerms(): Set<String> = loweredSeedTerms

    private fun rankEntry(entry: LexiconEntry, learnedWeight: Int, typedSequence: String): Int {
        val remainingDigits = (entry.digitSequence.length - typedSequence.length).coerceAtLeast(0)
        val completionBoost = max(0, 220 - 40 * remainingDigits)
        val exactLengthBoost = if (remainingDigits == 0) EXACT_LENGTH_BOOST else 0
        val seedBoost = if (entry.isSeeded) SEED_BOOST else 0
        val learnedBoost = learnedWeight * LEARNED_BOOST
        return entry.baseWeight * 10 + exactLengthBoost + completionBoost + seedBoost + learnedBoost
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
        return if (shouldCapitalize) word.replaceFirstChar { it.titlecase(Locale.US) } else word
    }

    private fun normalizeWord(word: String): String? {
        val normalized = word.trim().lowercase(Locale.US)
        return normalized.takeIf { it.matches(WORD_PATTERN) }
    }

    private fun capCandidates(candidates: List<IndexedEntry>): List<IndexedEntry> {
        val seeded = candidates.filter { it.entry.isSeeded }
        val remainingCapacity = (MAX_PREFIX_CANDIDATES - seeded.size).coerceAtLeast(0)
        val common = candidates
            .filterNot { it.entry.isSeeded }
            .sortedWith(
                compareByDescending<IndexedEntry> { it.entry.baseWeight }
                    .thenBy { it.entry.digitSequence.length }
                    .thenBy { it.normalizedWord },
            )
            .take(remainingCapacity)
        return (seeded + common).distinctBy { it.normalizedWord }
    }

    private fun ensureLearnedVisibility(normalized: String) {
        val entry = allEntriesByWord[normalized] ?: return
        for (length in 1..entry.entry.digitSequence.length) {
            val prefix = entry.entry.digitSequence.substring(0, length)
            learnedEntriesByPrefix
                .computeIfAbsent(prefix) { ConcurrentHashMap() }[normalized] = entry
        }
    }

    private fun cache(key: QueryKey, suggestions: List<Suggestion>) {
        synchronized(cacheLock) {
            cachedQuery = key
            cachedSuggestions = suggestions
        }
    }

    private fun invalidateCache() {
        synchronized(cacheLock) {
            cachedQuery = null
            cachedSuggestions = emptyList()
        }
    }
}

