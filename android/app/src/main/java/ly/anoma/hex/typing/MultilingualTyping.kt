package ly.anoma.hex.typing

import java.util.Locale
import kotlin.math.pow
import ly.anoma.hex.speech.Spoken

internal object TypingLanguages {
    const val MAX_LANGUAGES = 3

    val supported: List<Spoken> = Spoken.entries.filter { it.hasModel }

    fun parse(saved: String?): List<Spoken> = saved
        ?.split(',')
        ?.mapNotNull { Spoken.matching(it.trim()) }
        ?.filter { it.hasModel }
        ?.distinct()
        ?.take(MAX_LANGUAGES)
        .orEmpty()

    fun encode(languages: List<Spoken>): String = languages
        .filter { it.hasModel }
        .distinct()
        .take(MAX_LANGUAGES)
        .joinToString(",") { it.layoutCode }

    fun defaults(primary: Spoken?, systemLocales: List<String>): List<Spoken> =
        (listOfNotNull(primary?.takeIf { it.hasModel }) +
            systemLocales.mapNotNull { Spoken.matching(it) }.filter { it.hasModel })
            .distinct()
            .take(MAX_LANGUAGES)
            .ifEmpty { listOf(Spoken.English) }

    fun selected(saved: String?, primary: Spoken?, systemLocales: List<String>): List<Spoken> =
        if (saved != null) parse(saved).ifEmpty { defaults(primary, systemLocales) }
        else defaults(primary, systemLocales)

    fun active(enabled: Boolean, saved: String?, primary: Spoken?, systemLocales: List<String>): List<Spoken> =
        if (!enabled) emptyList() else selected(saved, primary, systemLocales)

    fun toggle(current: List<Spoken>, language: Spoken): List<Spoken> {
        if (!language.hasModel) return current
        if (language in current) {
            return if (current.size <= 1) current else current - language
        }
        return if (current.size >= MAX_LANGUAGES) current else current + language
    }
}

internal object ParagraphLanguage {
    const val WINDOW_WORDS = 8
    const val DECAY = 0.75
    const val PRIOR_SCALE = 0.4
    const val MAX_PRIOR_PENALTY = 4.5
    const val LEAD_MIN_MARGIN = 1.5
    const val KNOWN_LIST_COST = 14.5
    const val UNKNOWN_WORD_COST = 19.0

    private val BLANK_LINE = Regex("\\r?\\n[ \\t]*\\r?\\n")
    private val SINGLE_LETTER_HINTS = setOf("i", "é", "à", "è", "ò", "ù")

    class Estimate(
        val leadingIndex: Int,
        val penalties: DoubleArray,
        val deficits: DoubleArray,
    ) {
        val isNeutral get() = leadingIndex < 0
        fun penalty(index: Int): Double = penalties.getOrElse(index) { 0.0 }
    }

    fun currentParagraph(before: String): String {
        val match = BLANK_LINE.findAll(before).lastOrNull() ?: return before
        return before.substring(match.range.last + 1)
    }

    fun completedPrefix(before: String): String {
        if (!TypingWord.endsBareWord(before)) return before
        var end = before.length
        while (end > 0) {
            val c = before[end - 1]
            if (c.isLetter() || c == '\'' || c == '\u2019') end-- else break
        }
        return before.substring(0, end)
    }

    fun words(paragraph: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        val n = paragraph.length
        while (i < n) {
            while (i < n && !paragraph[i].isLetter()) i++
            if (i >= n) break
            val start = i
            while (i < n) {
                val c = paragraph[i]
                if (c.isLetter()) {
                    i++
                } else if ((c == '\'' || c == '\u2019') && i + 1 < n && paragraph[i + 1].isLetter()) {
                    i++
                } else {
                    break
                }
            }
            val prevChar = if (start > 0) paragraph[start - 1] else null
            val nextChar = if (i < n) paragraph[i] else null
            if (prevChar != null && (prevChar.isDigit() || prevChar in "@/.#_-:")) continue
            if (nextChar != null && (nextChar.isDigit() || nextChar in "@/.#_-:")) continue
            val token = paragraph.substring(start, i).replace('\u2019', '\'').lowercase(Locale.ROOT)
            if (token.length >= 2 || token in SINGLE_LETTER_HINTS) out.add(token)
        }
        return if (out.size > WINDOW_WORDS) out.subList(out.size - WINDOW_WORDS, out.size) else out
    }

    fun wordCost(decoder: SpatialDecoder, word: String, previous: String?): Double {
        val model = decoder.model
        val idx = model.index(word)
        if (idx >= 0) {
            val prevIdx = previous?.let { model.index(it) } ?: -1
            return model.languageCost(prevIdx, idx)
        }
        if (decoder.personal?.index(word)?.let { it >= 0 } == true) return UNKNOWN_WORD_COST
        model.validCost(word)?.let { return it }
        if (model.known(word)) return KNOWN_LIST_COST
        if (model.language == "en" && (word in englishFixes || word in TypingWord.suggestOnly)) return KNOWN_LIST_COST
        return UNKNOWN_WORD_COST
    }

    fun analyze(before: String, decoders: List<SpatialDecoder>): Estimate {
        val count = decoders.size
        if (count == 0) return Estimate(-1, DoubleArray(0), DoubleArray(0))
        if (count == 1) return Estimate(0, DoubleArray(1), DoubleArray(1))
        val tokens = words(currentParagraph(before))
        if (tokens.isEmpty()) return Estimate(-1, DoubleArray(count), DoubleArray(count))
        val deficits = DoubleArray(count)
        val costs = DoubleArray(count)
        for (k in tokens.indices) {
            val token = tokens[k]
            val prev = if (k > 0) tokens[k - 1] else null
            var best = Double.POSITIVE_INFINITY
            var anyKnown = false
            for (j in 0 until count) {
                val c = wordCost(decoders[j], token, prev)
                costs[j] = c
                if (c < UNKNOWN_WORD_COST) anyKnown = true
                if (c < best) best = c
            }
            if (!anyKnown) continue
            val age = tokens.lastIndex - k
            val weight = DECAY.pow(age)
            for (j in 0 until count) {
                deficits[j] += weight * (costs[j] - best)
            }
        }
        var bestIndex = 0
        var minDeficit = deficits[0]
        var secondDeficit = Double.POSITIVE_INFINITY
        for (j in 1 until count) {
            val d = deficits[j]
            if (d < minDeficit) {
                secondDeficit = minDeficit
                minDeficit = d
                bestIndex = j
            } else if (d < secondDeficit) {
                secondDeficit = d
            }
        }
        val margin = secondDeficit - minDeficit
        val leading = if (margin >= LEAD_MIN_MARGIN) bestIndex else -1
        val penalties = DoubleArray(count) { j ->
            minOf(MAX_PRIOR_PENALTY, PRIOR_SCALE * (deficits[j] - minDeficit))
        }
        return Estimate(leading, penalties, deficits)
    }
}

internal data class ChosenFix(val text: String, val language: String, val index: Int)
internal data class ChosenCorrection(val correction: Correction, val language: String, val index: Int)

internal class MultilingualWord(val words: List<TypingWord>) {
    init {
        require(words.isNotEmpty())
    }

    val primary: TypingWord get() = words[0]
    private val decoders: List<SpatialDecoder> = words.map { it.decoder }
    var estimate: ParagraphLanguage.Estimate = ParagraphLanguage.Estimate(-1, DoubleArray(words.size), DoubleArray(words.size))
        private set

    val token: String get() = primary.token
    val speed: Double get() = primary.speed
    val standIn: Boolean get() = primary.standIn
    val spatial: Boolean get() = primary.spatial

    var suggestSwearWords: Boolean
        get() = primary.suggestSwearWords
        set(value) { words.forEach { it.suggestSwearWords = value } }

    var letterSpaces: Boolean
        get() = primary.letterSpaces
        set(value) { words.forEach { it.letterSpaces = value } }

    var shiftedWords: Boolean
        get() = primary.shiftedWords
        set(value) { words.forEach { it.shiftedWords = value } }

    var addsCapitals: Boolean
        get() = primary.addsCapitals
        set(value) { words.forEach { it.addsCapitals = value } }

    var adaptive: AdaptiveTouch?
        get() = primary.adaptive
        set(value) { words.forEach { it.adaptive = value } }

    var fastTaps: FastTaps?
        get() = primary.fastTaps
        set(value) { words.forEach { it.fastTaps = value } }

    val activeLanguage: String get() = words[activeIndex()].decoder.model.language

    fun activeIndex(): Int = if (estimate.leadingIndex in words.indices) estimate.leadingIndex else 0

    fun wordFor(language: String): TypingWord? = words.firstOrNull { it.decoder.model.language == language }

    fun estimateFor(before: String): ParagraphLanguage.Estimate = ParagraphLanguage.analyze(before, decoders)

    fun reset(before: String = "") {
        words.forEach { it.reset(before) }
        estimate = ParagraphLanguage.analyze(before, decoders)
    }

    fun restored(text: String, before: String) {
        words.forEach { it.restored(text, before) }
        estimate = ParagraphLanguage.analyze(before, decoders)
    }

    fun letter(text: String, x: Double, y: Double, grid: KeyGrid, fast: Double = 0.0) {
        words.forEach { it.letter(text, x, y, grid, fast) }
    }

    fun apostrophe(mark: String) {
        words.forEach { it.apostrophe(mark) }
    }

    fun hardwareLetter(text: String) {
        words.forEach { it.hardwareLetter(text) }
    }

    fun explicit(text: String) {
        words.forEach { it.explicit(text) }
    }

    fun pop() {
        words.forEach { it.pop() }
    }

    fun popSecondary() {
        for (i in 1 until words.size) words[i].pop()
    }

    fun startsWord(before: String): Boolean = words.any { it.startsWord(before) }

    fun knows(spelling: String): Boolean = words.any { it.knows(spelling) }

    fun textReplacement(before: String): Correction? = words.firstNotNullOfOrNull { it.textReplacement(before) }

    fun likelierKey(hit: Char, near: Map<Char, Double>, keys: Collection<Char>): Char =
        words[activeIndex()].likelierKey(hit, near, keys)

    fun predictions(before: String, capitalize: Boolean? = null): List<String> {
        val current = ParagraphLanguage.analyze(before, decoders)
        estimate = current
        val idx = if (current.leadingIndex in words.indices) current.leadingIndex else 0
        return words[idx].predictions(before, capitalize)
    }

    fun swiped(reading: String, previous: String?, language: String? = null): String {
        val target = (language?.let(::wordFor) ?: words[activeIndex()])
        return target.swiped(reading, previous)
    }

    fun replacement(blocked: (String, String, String) -> Boolean = { _, _, _ -> false }): ChosenFix? {
        if (standIn || token.isEmpty()) return null
        for (i in words.indices) {
            val personal = words[i].decoder.personal
            personal?.shortcut(token.replace('\u2019', '\''))?.let {
                return ChosenFix(it, words[i].decoder.model.language, i)
            }
        }
        for (i in words.indices) {
            if (words[i].hasOwnWord(token)) {
                val ownFix = words[i].replacement()
                return ownFix?.takeUnless { blocked(words[i].decoder.model.language, token, it) }
                    ?.let { ChosenFix(it, words[i].decoder.model.language, i) }
            }
        }
        val lower = token.lowercase(Locale.ROOT).replace('\u2019', '\'')
        val neutral = estimate.isNeutral
        val leading = estimate.leadingIndex
        if (token.length == 1) {
            val targetIdx = if (leading in words.indices) leading else words.indexOfFirst { it.decoder.model.language == "en" }.takeIf { it >= 0 } ?: 0
            val fix = words[targetIdx].replacement() ?: return null
            val lang = words[targetIdx].decoder.model.language
            return fix.takeUnless { blocked(lang, token, it) }?.let { ChosenFix(it, lang, targetIdx) }
        }
        var bestLiteralCost = Double.POSITIVE_INFINITY
        var bestLiteralIdx = -1
        var anyInModel = false
        for (i in words.indices) {
            val w = words[i]
            val inModel = w.hasInModel(lower)
            if (inModel) anyInModel = true
            if (inModel || w.knows(lower)) {
                val score = w.comparableLiteralCost() + estimate.penalty(i)
                if (score < bestLiteralCost) {
                    bestLiteralCost = score
                    bestLiteralIdx = i
                }
            }
        }
        if (neutral && anyInModel && bestLiteralIdx >= 0) {
            val litWord = words[bestLiteralIdx]
            val litFix = litWord.replacement()
            if (litFix != null) {
                val lang = litWord.decoder.model.language
                val sameFold = SpatialDecoder.foldAccents(litFix.lowercase(Locale.ROOT)) == SpatialDecoder.foldAccents(lower)
                if (sameFold || litFix.equals(token, ignoreCase = true)) {
                    return litFix.takeUnless { blocked(lang, token, it) }?.let { ChosenFix(it, lang, bestLiteralIdx) }
                }
            }
            return null
        }
        var bestFix: ChosenFix? = null
        var bestFixScore = Double.POSITIVE_INFINITY
        for (i in words.indices) {
            val w = words[i]
            val lang = w.decoder.model.language
            val fix = w.replacement() ?: continue
            if (blocked(lang, token, fix)) continue
            val rawCost = w.comparableFixCost(fix)
            if (!rawCost.isFinite()) continue
            val score = rawCost + estimate.penalty(i)
            val isSameBase = SpatialDecoder.foldAccents(fix.lowercase(Locale.ROOT)) == SpatialDecoder.foldAccents(lower)
            val isEnglishContraction = lang == "en" && englishFixes[lower]?.equals(fix, ignoreCase = true) == true
            val isExactCaseFix = fix.equals(token, ignoreCase = true)
            if (bestLiteralIdx >= 0 && bestLiteralIdx != i) {
                val literalInModel = words[bestLiteralIdx].hasInModel(lower)
                val requiredMargin = when {
                    isExactCaseFix -> 0.0
                    isEnglishContraction && leading == i -> 0.0
                    isSameBase && leading == i -> 0.5
                    isSameBase && !literalInModel -> 1.0
                    literalInModel -> 5.0
                    else -> 2.0
                }
                if (bestLiteralCost - score < requiredMargin) continue
            }
            if (score < bestFixScore) {
                bestFixScore = score
                bestFix = ChosenFix(fix, lang, i)
            }
        }
        return bestFix
    }

    fun strip(
        autocorrect: Boolean = true,
        nearWords: Boolean = autocorrect,
        blocked: (String, String, String) -> Boolean = { _, _, _ -> false },
    ): List<Suggestion> {
        if (token.length !in 1..TypingWord.MAX_LENGTH) return emptyList()
        val typed = Suggestion(token, Suggestion.Kind.Typed)
        for (w in words) {
            w.decoder.personal?.shortcut(token.replace('\u2019', '\''))?.let {
                return listOf(typed, Suggestion(it, Suggestion.Kind.Fix))
            }
        }
        val chosenFix = if (autocorrect && !standIn) replacement(blocked) else null
        val chosenNear = if (!autocorrect && nearWords && !standIn) replacement { _, _, _ -> false } else null
        val lower = token.lowercase(Locale.ROOT).replace('\u2019', '\'')
        val showTyped = standIn || chosenFix != null || chosenNear != null || words.any { it.isBlockedWord(token) || it.knows(lower) }
        val limit = if (showTyped) 2 else 3
        val lowered = !addsCapitals && token.none { it.isUpperCase() }
        val pool = ArrayList<String>(4)
        fun add(text: String) {
            val own = words.any { it.decoder.personal?.owns(text) == true }
            val s = if (lowered && !own) text.lowercase(Locale.ROOT) else text
            if (pool.size < limit && !s.equals(token, ignoreCase = true) && pool.none { it.equals(s, ignoreCase = true) } &&
                words.none { it.isBlockedWord(s) }) {
                pool.add(s)
            }
        }
        chosenFix?.let { pool.add(it.text) }
        chosenNear?.let { add(it.text) }
        val scoredCandidates = ArrayList<Pair<String, Double>>()
        for (i in words.indices) {
            val w = words[i]
            val penalty = estimate.penalty(i)
            val lang = w.decoder.model.language
            if (nearWords && !standIn) {
                val ownFix = w.replacement()
                if (ownFix != null && !ownFix.equals(token, ignoreCase = true)) {
                    val cost = w.comparableFixCost(ownFix)
                    if (cost.isFinite()) scoredCandidates.add(ownFix to cost + penalty)
                }
                if (lang == "en") {
                    TypingWord.suggestOnly[lower]?.let {
                        scoredCandidates.add(w.formatCased(it) to 9.0 + penalty)
                    }
                }
            }
            if (token.length >= 2) {
                w.decoder.personal?.completions(token.replace('\u2019', '\''))?.firstOrNull()?.let {
                    scoredCandidates.add(it to 5.0 + penalty)
                }
            }
            if (nearWords && !standIn && spatial && token.length >= 3 && !w.isProtectedToken()) {
                w.spatialDecision()?.readings?.forEach { r ->
                    scoredCandidates.add(w.formatCased(r.text) to r.comparable + penalty)
                }
            }
            for ((comp, cost) in w.rawCompletions(limit)) {
                scoredCandidates.add(comp to cost + penalty)
            }
        }
        scoredCandidates.sortBy { it.second }
        for ((text, _) in scoredCandidates) {
            add(text)
            if (pool.size >= limit) break
        }
        if (pool.isEmpty()) return listOf(typed)
        val first = if (chosenFix != null) Suggestion(chosenFix.text, Suggestion.Kind.Fix) else Suggestion(pool[0], Suggestion.Kind.Word)
        val rest = listOf(first) + pool.drop(1).map { Suggestion(it, Suggestion.Kind.Word) }
        return if (showTyped) listOf(typed) + rest else rest
    }

    fun finish(
        ending: Char = ' ',
        space: KeyPoint? = null,
        grid: KeyGrid? = null,
        commit: (String) -> String = { it },
        blocked: (String, String, String) -> Boolean = { _, _, _ -> false },
    ): ChosenCorrection? {
        if (standIn || token.isEmpty() || (ending == '.' && words.any { it.isAbbreviation(token) })) {
            words.forEach { it.clearFinishedState() }
            return null
        }
        val activeIdx = activeIndex()
        val mergeWinner = words[activeIdx].mergeWithPrevious(
            blocked = { o, r -> blocked(words[activeIdx].decoder.model.language, o, r) },
            commit = commit,
        )
        if (mergeWinner != null) {
            val finalCorr = Correction(mergeWinner.original, commit(mergeWinner.replacement))
            val lang = words[activeIdx].decoder.model.language
            if (ending == ' ') words.forEach { it.finishRemember(finalCorr, space, grid) } else words.forEach { it.clearFinishedState() }
            return ChosenCorrection(finalCorr, lang, activeIdx)
        }
        val chosen = replacement { lang, orig, repl -> blocked(lang, orig, commit(repl)) }
        val fix = chosen?.text
        val now = fix ?: token
        val winnerIdx = chosen?.index ?: bestLanguageForToken(now)
        val winner = words[winnerIdx]
        val winnerLang = winner.decoder.model.language
        val prevPair = winner.finishedBefore()
        var revised: String? = null
        if (prevPair != null) {
            val prevText = prevPair.first
            val prevTyped = prevPair.second
            if ('\'' !in prevTyped.replace('\u2019', '\'') && !ContextWords.keepsTypedAccent(winnerLang, prevTyped)) {
                revised = winner.reviseWordBefore(prevText, now)
                    ?.takeUnless { blocked(winnerLang, "$prevText $token", commit("$it $now")) }
                if (revised == null) {
                    val beforePrev = winner.contextBefore().dropLast((prevText.length + 1).coerceAtMost(winner.contextBefore().length))
                    if (ParagraphLanguage.analyze(beforePrev, decoders).isNeutral) {
                        val nextEstimate = ParagraphLanguage.analyze(now, decoders)
                        val detectedIdx = nextEstimate.leadingIndex
                        if (detectedIdx in words.indices) {
                            val detectedWord = words[detectedIdx]
                            val detectedLang = detectedWord.decoder.model.language
                            if (!detectedWord.hasInModel(prevText)) {
                                val prevPrev = TypingWord.previousWord(beforePrev).takeIf { it.isNotEmpty() }
                                val crossRev = detectedWord.englishSureRevision(prevText, prevPrev)
                                    ?: detectedWord.accentOnlyRevision(prevText, prevPrev)
                                if (crossRev != null && !blocked(detectedLang, "$prevText $token", commit("$crossRev $now"))) {
                                    revised = crossRev
                                }
                            }
                        }
                    }
                }
            }
        }
        val raw = if (fix != null || revised != null) {
            val orig = (if (revised != null) prevPair!!.first + " " else "") + token
            val repl = (revised?.let { "$it " } ?: "") + now
            Correction(orig, commit(repl)).takeUnless { blocked(winnerLang, it.original, it.replacement) }
        } else null
        if (ending == ' ') {
            words.forEach { it.finishRemember(raw, space, grid) }
        } else {
            words.forEach { it.clearFinishedState() }
        }
        return raw?.let { ChosenCorrection(it, winnerLang, winnerIdx) }
    }

    private fun bestLanguageForToken(text: String): Int {
        val lower = text.lowercase(Locale.ROOT).replace('\u2019', '\'')
        var bestIdx = activeIndex()
        var bestScore = Double.POSITIVE_INFINITY
        for (i in words.indices) {
            val cost = ParagraphLanguage.wordCost(decoders[i], lower, words[i].previousToken()) + estimate.penalty(i)
            if (cost < bestScore) {
                bestScore = cost
                bestIdx = i
            }
        }
        return bestIdx
    }
}

internal interface SwipeSource {
    data class Result(val readings: List<String>, val languages: Map<String, String>)
    fun read(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, grid: KeyGrid, previous: String?, limit: Int): Result
}

internal class SingleSwipeSource(private val reader: SwipeReader) : SwipeSource {
    override fun read(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, grid: KeyGrid, previous: String?, limit: Int): SwipeSource.Result {
        val ranked = reader.ranked(reader.decode(xs, ys, times, count, grid, previous, limit).candidates)
        val lang = reader.model.language
        return SwipeSource.Result(ranked, ranked.associate { it.lowercase(Locale.ROOT) to lang })
    }
}

internal class MultilingualSwipeSource(private val entries: List<Pair<SwipeReader, Double>>) : SwipeSource {
    override fun read(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, grid: KeyGrid, previous: String?, limit: Int): SwipeSource.Result {
        val best = HashMap<String, Triple<String, Double, String>>()
        for ((reader, penalty) in entries) {
            val lang = reader.model.language
            val candidates = reader.scored(reader.decode(xs, ys, times, count, grid, previous, limit).candidates)
            for (c in candidates) {
                val key = c.text.lowercase(Locale.ROOT)
                val adjusted = c.cost + penalty
                val current = best[key]
                if (current == null || adjusted < current.second) {
                    best[key] = Triple(c.text, adjusted, lang)
                }
            }
        }
        val sorted = best.values.sortedWith(compareBy<Triple<String, Double, String>> { it.second }.thenBy { it.first }).take(limit)
        val readings = sorted.map { it.first }
        val languages = sorted.associate { it.first.lowercase(Locale.ROOT) to it.third }
        return SwipeSource.Result(readings, languages)
    }
}
