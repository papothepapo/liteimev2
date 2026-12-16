package com.android.liteime.typing

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class WeightedLexiconRepository(
    baseEntries: List<LexiconEntry>,
    seedTerms: Set<String>,
    learnedWords: Map<String, Int> = emptyMap(),
) : LexiconRepository {
    private companion object {
        const val MAX_PREFIX_CANDIDATES = 256

        // Seed terms missing from the frequency list get a modest pseudo-frequency
        // instead of a flat bonus that would outrank every real frequency rank.
        const val SEED_BASE_WEIGHT = 1_000

        // Ranking is multiplicative in the base weight so length and learning
        // adjustments cannot overwhelm large frequency differences.
        const val SCORE_SCALE = 1_000L
        const val EXACT_LENGTH_MULTIPLIER = 1_500L
        const val COMPLETION_PENALTY_PER_DIGIT = 100L
        const val MIN_COMPLETION_MULTIPLIER = 300L

        const val LEARNED_BOOST_PER_ACCEPT = 300
        const val MAX_LEARNED_ACCEPTS = 20

        val WORD_PATTERN = Regex("[a-z]+(?:'[a-z]+)*")
    }

    private data class IndexedEntry(
        val entry: LexiconEntry,
        val normalizedWord: String,
    )

    private data class RankedEntry(
        val entry: LexiconEntry,
        val normalizedWord: String,
        val score: Long,
        val learnedWeight: Int,
    )

    private data class QueryKey(
        val sequence: String,
        val capitalizeNextWord: Boolean,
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
    private var cacheGeneration = 0L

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
                    baseWeight = SEED_BASE_WEIGHT,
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

        val capitalizeNextWord = shouldCapitalizeNextWord(context.textBeforeCursor)
        val key = QueryKey(
            sequence = normalizedSequence,
            capitalizeNextWord = capitalizeNextWord,
            limit = limit,
        )
        val queryGeneration: Long
        synchronized(cacheLock) {
            if (key == cachedQuery) return cachedSuggestions
            queryGeneration = cacheGeneration
        }

        val candidates = (entriesByPrefix[normalizedSequence].orEmpty() +
            learnedEntriesByPrefix[normalizedSequence].orEmpty().values)
            .distinctBy { it.normalizedWord }
        if (candidates.isEmpty()) {
            cache(key, emptyList(), queryGeneration)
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
            val text = applySentenceCase(candidate.entry.word, capitalizeNextWord)
            if (!seenTexts.add(text)) continue
            result += Suggestion(
                text = text,
                score = candidate.score.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                isLearned = candidate.learnedWeight > 0,
                isSeeded = candidate.entry.isSeeded,
            )
            if (result.size == limit) break
        }
        val immutableResult = result.toList()
        cache(key, immutableResult, queryGeneration)
        return immutableResult
    }

    override fun recordAcceptedWord(word: String) {
        val normalized = normalizeWord(word) ?: return
        learnedCounts.merge(normalized, 1) { current, increment -> safeAdd(current, increment) }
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

    override fun customSeedTerms(): Set<String> = loweredSeedTerms

    private fun rankEntry(entry: LexiconEntry, learnedWeight: Int, typedSequence: String): Long {
        val remainingDigits = (entry.digitSequence.length - typedSequence.length).coerceAtLeast(0)
        val lengthMultiplier = if (remainingDigits == 0) {
            EXACT_LENGTH_MULTIPLIER
        } else {
            (SCORE_SCALE - COMPLETION_PENALTY_PER_DIGIT * remainingDigits)
                .coerceAtLeast(MIN_COMPLETION_MULTIPLIER)
        }
        val cappedLearnedWeight = learnedWeight.coerceIn(0, MAX_LEARNED_ACCEPTS)
        val learnedBonus = cappedLearnedWeight.toLong() * LEARNED_BOOST_PER_ACCEPT
        val effectiveWeight = entry.baseWeight.coerceAtLeast(0).toLong() + learnedBonus
        return effectiveWeight * lengthMultiplier
    }

    private fun shouldCapitalizeNextWord(textBeforeCursor: String): Boolean {
        val before = textBeforeCursor.trimEnd(' ', '\t')
        val lastChar = before.lastOrNull()
        return before.isEmpty() ||
            lastChar == '.' ||
            lastChar == '!' ||
            lastChar == '?' ||
            lastChar == '\n'
    }

    private fun applySentenceCase(word: String, capitalizeNextWord: Boolean): String =
        if (capitalizeNextWord) word.replaceFirstChar { it.titlecase(Locale.US) } else word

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

    private fun cache(key: QueryKey, suggestions: List<Suggestion>, generation: Long) {
        synchronized(cacheLock) {
            if (generation != cacheGeneration) return
            cachedQuery = key
            cachedSuggestions = suggestions
        }
    }

    private fun invalidateCache() {
        synchronized(cacheLock) {
            cacheGeneration += 1
            cachedQuery = null
            cachedSuggestions = emptyList()
        }
    }

    private fun safeAdd(current: Int, increment: Int): Int =
        if (current >= Int.MAX_VALUE - increment) Int.MAX_VALUE else current + increment
}
