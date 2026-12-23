package ly.anoma.hex.typing

import java.io.File
import java.util.Random
import ly.anoma.hex.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultilingualTypingTest {
    private val modelsDir = File("src/main/assets/typing")

    private fun decoder(code: String): SpatialDecoder {
        val model = TypingModel.file(File(modelsDir, "$code.hextm"), code)
        return SpatialDecoder(model)
    }

    private fun multi(vararg codes: String): MultilingualWord =
        MultilingualWord(codes.map { TypingWord(decoder(it), spatial = true) })

    private val qwerty = KeyGrid(buildMap {
        for ((row, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex()) {
            for ((i, c) in letters.withIndex()) {
                put(c, KeyPoint(201 + (i - (letters.length - 1) / 2.0) * 39.5, 66.5 + 56 * row))
            }
        }
    }, 39.5, 56.0)

    private fun MultilingualWord.typeWord(text: String) {
        for (c in text) {
            val p = qwerty.centres.getValue(c.lowercaseChar())
            letter(c.toString(), p.x, p.y, qwerty)
        }
    }

    private fun MultilingualWord.typeSentence(vararg tokens: String): String {
        val sb = StringBuilder()
        for (tok in tokens) {
            reset(sb.toString())
            typeWord(tok)
            val chosen = finish(' ', grid = qwerty)
            if (chosen != null) {
                val orig = chosen.correction.original
                if (orig.length > tok.length && sb.endsWith(orig.dropLast(tok.length))) {
                    sb.delete(sb.length - (orig.length - tok.length), sb.length)
                }
                sb.append(chosen.correction.replacement)
            } else {
                sb.append(tok)
            }
            sb.append(' ')
        }
        return sb.toString().trimEnd()
    }

    @Test fun typingLanguagesSelectionAndDefaults() {
        assertEquals(
            listOf(Spoken.English, Spoken.Portuguese),
            TypingLanguages.defaults(Spoken.English, listOf("en", "pt")),
        )
        assertEquals(
            listOf(Spoken.English, Spoken.Portuguese, Spoken.German),
            TypingLanguages.defaults(Spoken.English, listOf("en", "pt", "de", "fr")),
        )
        assertTrue(TypingLanguages.active(false, "en,pt", Spoken.English, listOf("en", "pt")).isEmpty())
        assertEquals(
            listOf(Spoken.German, Spoken.Portuguese),
            TypingLanguages.active(true, "de,pt", Spoken.English, listOf("en")),
        )
        assertEquals(
            listOf(Spoken.English),
            TypingLanguages.toggle(listOf(Spoken.English), Spoken.English),
        )
        val two = TypingLanguages.toggle(listOf(Spoken.English), Spoken.Portuguese)
        assertEquals(listOf(Spoken.English, Spoken.Portuguese), two)
        val three = TypingLanguages.toggle(two, Spoken.German)
        assertEquals(listOf(Spoken.English, Spoken.Portuguese, Spoken.German), three)
        assertEquals(three, TypingLanguages.toggle(three, Spoken.French))
        assertEquals(listOf(Spoken.English, Spoken.German), TypingLanguages.toggle(three, Spoken.Portuguese))
        assertEquals(listOf(Spoken.English, Spoken.Portuguese), TypingLanguages.parse("en,ru,pt,ar"))
    }

    @Test fun paragraphLanguageDetectsAndResetsOnBlankLine() {
        val decoders = listOf(decoder("en"), decoder("pt"))

        val empty = ParagraphLanguage.analyze("", decoders)
        assertTrue(empty.isNeutral)
        assertEquals(0.0, empty.penalty(0), 1e-6)
        assertEquals(0.0, empty.penalty(1), 1e-6)

        val pt = ParagraphLanguage.analyze("olá tudo bem ", decoders)
        assertEquals(1, pt.leadingIndex)
        assertEquals(0.0, pt.penalty(1), 1e-6)
        assertTrue("English penalized in Portuguese paragraph", pt.penalty(0) >= 3.0)

        val en = ParagraphLanguage.analyze("hello how are you ", decoders)
        assertEquals(0, en.leadingIndex)
        assertEquals(0.0, en.penalty(0), 1e-6)
        assertTrue("Portuguese penalized in English paragraph", en.penalty(1) >= 3.0)

        val singleNewline = ParagraphLanguage.analyze("olá tudo bem\n", decoders)
        assertEquals(1, singleNewline.leadingIndex)

        val doubleNewline = ParagraphLanguage.analyze("olá tudo bem\n\n", decoders)
        assertTrue("Blank line resets paragraph context to neutral", doubleNewline.isNeutral)

        val switchedParagraph = ParagraphLanguage.analyze("olá tudo bem\n\nhello how ", decoders)
        assertEquals(0, switchedParagraph.leadingIndex)
        assertEquals("hello how ", ParagraphLanguage.currentParagraph("olá tudo bem\n\nhello how "))
        assertEquals("ich komme ", ParagraphLanguage.completedPrefix("ich komme morg"))
        assertEquals("ich komme ", ParagraphLanguage.completedPrefix("ich komme morgen"))
        assertEquals("ich komme ", ParagraphLanguage.completedPrefix("ich komme "))
        assertEquals("", ParagraphLanguage.completedPrefix("don't"))
    }

    @Test fun paragraphLanguageKeepsSentenceThroughSingleLoanwordAndSwitchesOnTwoWords() {
        val decoders = listOf(decoder("en"), decoder("pt"))

        val loanword = ParagraphLanguage.analyze("vamos ter uma meeting ", decoders)
        assertEquals(1, loanword.leadingIndex)

        val switched = ParagraphLanguage.analyze("vamos ter uma tomorrow morning please ", decoders)
        assertEquals(0, switched.leadingIndex)
    }

    @Test fun englishAndPortugueseTypingRestoresAccentsAndPreservesBothLanguages() {
        val m = multi("en", "pt")

        val ptResult = m.typeSentence("entao", "tudo", "bem", "voce", "nao", "vai", "amanha")
        assertTrue("Restored então: $ptResult", ptResult.startsWith("então "))
        assertTrue("Kept tudo bem: $ptResult", "tudo bem" in ptResult)
        assertTrue("Restored você: $ptResult", "você" in ptResult)
        assertTrue("Restored não: $ptResult", "não" in ptResult)
        assertTrue("Restored amanhã: $ptResult", ptResult.endsWith("amanhã"))

        val enResult = m.typeSentence("hello", "how", "are", "you", "dont", "forget")
        assertEquals("hello how are you don't forget", enResult)
    }

    @Test fun sloppyPortugueseWordFavorsPortugueseInPortugueseSentence() {
        val m = multi("en", "pt")
        m.reset("olá tudo ")
        m.typeWord("brm")
        val chosen = m.finish(' ', grid = qwerty)
        assertNotNull(chosen)
        assertEquals("pt", chosen!!.language)
        assertEquals("bem", chosen.correction.replacement)
    }

    @Test fun ambiguousWordAteFollowsParagraphLanguageAndRevisesFromNeutralStart() {
        val m = multi("en", "pt")

        m.reset("I ")
        m.typeWord("ate")
        assertNull("English keeps ate", m.finish(' ', grid = qwerty))

        m.reset("vamos ficar ")
        m.typeWord("ate")
        val ptFix = m.finish(' ', grid = qwerty)
        assertNotNull("Portuguese fixes ate to até", ptFix)
        assertEquals("até", ptFix!!.correction.replacement)
        assertEquals("pt", ptFix.language)

        val revised = m.typeSentence("ate", "amanha")
        assertEquals("até amanhã", revised)
    }

    @Test fun doubleEnterResetsLanguageBetweenParagraphs() {
        val m = multi("en", "pt")

        val ptPreds = m.predictions("bom dia tudo ")
        assertTrue("Portuguese next words after Portuguese sentence: $ptPreds", ptPreds.isNotEmpty())
        val ptDec = m.wordFor("pt")!!.decoder.model
        assertTrue(ptPreds.any { ptDec.index(it.lowercase()) >= 0 })

        m.reset("bom dia tudo bem\n\n")
        assertTrue(m.estimate.isNeutral)

        m.reset("bom dia tudo bem\n\nhello how ")
        assertEquals("en", m.activeLanguage)
        m.typeWord("dont")
        val fix = m.finish(' ', grid = qwerty)
        assertNotNull(fix)
        assertEquals("don't", fix!!.correction.replacement)
        assertEquals("en", fix.language)
    }

    @Test fun englishAndGermanWorkTogetherOnQwerty() {
        val m = multi("en", "de")

        val deSentence = m.typeSentence("ich", "mochte", "ein", "haus")
        assertTrue("German umlaut restored on QWERTY: $deSentence", "möchte" in deSentence)
        assertTrue("German noun capitalized: $deSentence", "Haus" in deSentence)

        val imEnglish = m.typeSentence("Im", "going")
        assertEquals("I'm going", imEnglish)

        val imGerman = m.typeSentence("Im", "Haus")
        assertEquals("Im Haus", imGerman)
    }

    @Test fun germanAndPortugueseWorkWithoutEnglish() {
        val m = multi("de", "pt")

        val ptResult = m.typeSentence("obrigado", "voce", "nao", "precisa")
        assertTrue("Portuguese detected alongside German: $ptResult", "você não" in ptResult)

        val deResult = m.typeSentence("danke", "ich", "mochte", "wasser")
        assertTrue("German detected alongside Portuguese: $deResult", "möchte" in deResult)
    }

    @Test fun multilingualSwipeReadsBothEnglishAndPortugueseOnQwerty() {
        val en = decoder("en")
        val pt = decoder("pt")
        val source = MultilingualSwipeSource(listOf(en.swipe to 0.0, pt.swipe to 0.0))

        fun swipePath(word: String): Triple<DoubleArray, DoubleArray, Int> {
            val pts = ArrayList<KeyPoint>()
            for (i in 0 until word.length - 1) {
                val a = qwerty.centres.getValue(word[i])
                val b = qwerty.centres.getValue(word[i + 1])
                for (s in 0 until 6) {
                    val t = s / 6.0
                    pts.add(KeyPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
                }
            }
            pts.add(qwerty.centres.getValue(word.last()))
            return Triple(
                DoubleArray(pts.size) { pts[it].x },
                DoubleArray(pts.size) { pts[it].y },
                pts.size,
            )
        }

        val (ptX, ptY, ptN) = swipePath("obrigado")
        val ptSwipe = source.read(ptX, ptY, null, ptN, qwerty, null, 4)
        assertEquals("obrigado", ptSwipe.readings.firstOrNull())
        assertEquals("pt", ptSwipe.languages["obrigado"])

        val (enX, enY, enN) = swipePath("tomorrow")
        val enSwipe = source.read(enX, enY, null, enN, qwerty, null, 4)
        assertEquals("tomorrow", enSwipe.readings.firstOrNull())
        assertEquals("en", enSwipe.languages["tomorrow"])
    }

    @Test fun stripOffersPortugueseFixAndCompletionsWithoutSwitching() {
        val m = multi("en", "pt")
        m.reset("bom dia ")
        m.typeWord("voce")
        val strip = m.strip(autocorrect = true)
        assertTrue("Strip offers você fix: $strip", strip.any { it.text == "você" && it.kind == Suggestion.Kind.Fix })

        m.reset("hello how are ")
        m.typeWord("dont")
        val enStrip = m.strip(autocorrect = true)
        assertTrue("Strip offers don't fix: $enStrip", enStrip.any { it.text == "don't" && it.kind == Suggestion.Kind.Fix })
    }

    @Test fun threeLanguagesWorkTogetherOnQwerty() {
        val m = multi("en", "pt", "de")

        val pt = m.typeSentence("obrigado", "voce", "nao", "precisa")
        assertTrue("Portuguese works with 3 languages: $pt", "você não" in pt)

        val en = m.typeSentence("thanks", "you", "dont", "need")
        assertEquals("thanks you don't need", en)

        val de = m.typeSentence("danke", "ich", "mochte", "haus")
        assertTrue("German works with 3 languages: $de", "möchte" in de && "Haus" in de)
    }

    @Test fun spatialComparableAndLiteralComparableInvariants() {
        val en = decoder("en")
        val pt = decoder("pt")
        val de = decoder("de")

        for (dec in listOf(en, pt, de)) {
            assertEquals(Double.POSITIVE_INFINITY, dec.literalComparable("", emptyList(), -1), 0.0)
            assertEquals(Double.POSITIVE_INFINITY, dec.literalComparable("don't", emptyList(), -1), 0.0)
            assertEquals(Double.POSITIVE_INFINITY, dec.literalComparable("123", emptyList(), -1), 0.0)
            assertEquals(Double.POSITIVE_INFINITY, dec.literalComparable("a@b", emptyList(), -1), 0.0)
        }

        val firstModelWord = en.model.text(0)
        assertEquals(
            SpatialDecoder.CROSS_LM_WEIGHT * en.model.languageCost(-1, 0),
            en.literalComparable(firstModelWord, emptyList(), -1),
            1e-6,
        )
        en.personal = PersonalWords(en.model, listOf("xyzpersonal"), emptyMap())
        assertEquals(
            SpatialDecoder.CROSS_LM_WEIGHT * SpatialDecoder.USER_WORD_COST,
            en.literalComparable("xyzpersonal", emptyList(), -1),
            1e-6,
        )
        en.personal = null

        val rng = Random(42L)
        val sampleWords = mapOf(
            en to listOf("hello", "world", "tomorrow", "because", "house", "meeting", "water"),
            pt to listOf("obrigado", "amanha", "porque", "casa", "agua", "tudo", "voce"),
            de to listOf("danke", "morgen", "wasser", "haus", "bitte", "ich", "gehen"),
        )
        for ((dec, words) in sampleWords) {
            for (word in words) {
                val exactTaps = word.map { c ->
                    val p = qwerty.centres.getValue(c)
                    dec.score(qwerty, p.x, p.y)
                }
                val exactLiteral = dec.literalComparable(word, exactTaps, -1)
                assertTrue("Finite literalComparable for $word", exactLiteral.isFinite() && exactLiteral >= 0.0)

                val jitterTaps = word.map { c ->
                    val p = qwerty.centres.getValue(c)
                    val dx = (rng.nextDouble() - 0.5) * 18.0
                    val dy = (rng.nextDouble() - 0.5) * 18.0
                    dec.score(qwerty, p.x + dx, p.y + dy)
                }
                val jitterLiteral = dec.literalComparable(word, jitterTaps, -1)
                assertTrue("Jitter never lowers literalComparable for $word", jitterLiteral + 1e-9 >= exactLiteral)

                val decision = dec.decide(word, jitterTaps, -1, false)
                for (reading in decision.readings) {
                    assertTrue("Finite comparable for ${reading.text}", reading.comparable.isFinite() && reading.comparable >= 0.0)
                    if (dec.model.language == "en") {
                        assertTrue("English comparable removes extra 0.25 lmWeight", reading.comparable <= reading.cost + 1e-9)
                    } else {
                        assertEquals("Non-English comparable matches cost", reading.cost, reading.comparable, 1e-6)
                    }
                }
            }
        }
    }

    @Test fun swipeScoredAndMultilingualSwipeInvariants() {
        val en = decoder("en")
        val pt = decoder("pt")
        val de = decoder("de")

        for (dec in listOf(en, pt, de)) {
            assertTrue(dec.swipe.scored(emptyList()).isEmpty())
            val tied = listOf(
                SwipeDecoder.Candidate("alpha", 5.0),
                SwipeDecoder.Candidate("beta", 5.0),
                SwipeDecoder.Candidate("gamma", 2.0),
                SwipeDecoder.Candidate("delta", 1e6),
                SwipeDecoder.Candidate("zero", 0.0),
            )
            val scored = dec.swipe.scored(tied)
            assertEquals(tied.size, scored.size)
            for (i in 1 until scored.size) {
                assertTrue("Monotone swipe costs", scored[i - 1].cost <= scored[i].cost)
                assertTrue("Finite swipe cost", scored[i].cost.isFinite())
            }
            val alphaIdx = scored.indexOfFirst { it.text == "alpha" }
            val betaIdx = scored.indexOfFirst { it.text == "beta" }
            assertTrue("Exact cost tie keeps input order", alphaIdx < betaIdx)
        }

        val source = MultilingualSwipeSource(listOf(en.swipe to 0.0, pt.swipe to 0.0))
        val emptySwipe = source.read(DoubleArray(0), DoubleArray(0), null, 0, qwerty, null, 4)
        assertTrue(emptySwipe.readings.isEmpty())
        assertTrue(emptySwipe.languages.isEmpty())

        val singlePt = source.read(doubleArrayOf(200.0), doubleArrayOf(66.5), null, 1, qwerty, null, 4)
        assertTrue(singlePt.readings.isEmpty())
    }

    @Test fun paragraphLanguageInvariantsAcrossSeededInputs() {
        val decoders = listOf(decoder("en"), decoder("pt"), decoder("de"))
        val reversed = decoders.reversed()

        val neutralInputs = listOf(
            "",
            "   \t  ",
            "12345 67890 !@#\$%^&*()",
            "user@example.com https://anoma.ly/hex foo_bar",
            "olá tudo bem\n\n",
            "hello world\r\n   \t\r\n",
            "ich möchte wasser\n \n",
        )
        for (text in neutralInputs) {
            val est = ParagraphLanguage.analyze(text, decoders)
            assertTrue("Expected neutral for '$text'", est.isNeutral)
            assertEquals(-1, est.leadingIndex)
            for (i in -1..decoders.size) {
                assertEquals(0.0, est.penalty(i), 1e-9)
            }
        }

        assertTrue(ParagraphLanguage.analyze("hello", emptyList()).isNeutral)
        val single = ParagraphLanguage.analyze("hello", listOf(decoders[0]))
        assertEquals(0, single.leadingIndex)
        assertEquals(0.0, single.penalty(0), 1e-9)

        val vocab = listOf(
            "hello", "tomorrow", "because", "meeting", "water",
            "obrigado", "amanhã", "você", "não", "tudo",
            "danke", "ich", "möchte", "wasser", "morgen",
            "xyzqwk", "123", "\n", "\n\n",
        )
        val rng = Random(1337L)
        repeat(80) {
            val len = rng.nextInt(14)
            val text = buildString {
                repeat(len) {
                    append(vocab[rng.nextInt(vocab.size)])
                    append(' ')
                }
            }
            val est = ParagraphLanguage.analyze(text, decoders)
            val revEst = ParagraphLanguage.analyze(text, reversed)
            for (i in decoders.indices) {
                val p = est.penalty(i)
                assertTrue("Penalty finite and bounded: $p", p.isFinite() && p in 0.0..ParagraphLanguage.MAX_PRIOR_PENALTY)
            }
            if (!est.isNeutral) {
                assertEquals(0.0, est.penalty(est.leadingIndex), 1e-9)
                for (i in decoders.indices) {
                    if (i != est.leadingIndex) assertTrue("Non-leading language penalized", est.penalty(i) > 0.0)
                }
                val fwdLang = decoders[est.leadingIndex].model.language
                val revLang = if (revEst.isNeutral) null else reversed[revEst.leadingIndex].model.language
                assertEquals("Permutation invariant leader for '$text'", fwdLang, revLang)
            }
        }
    }

    @Test fun typingWordHelpersPinBoundariesAndGuards() {
        val pt = TypingWord(decoder("pt"), spatial = true)
        assertTrue(pt.hasInModel(pt.decoder.model.text(0)))
        assertTrue(pt.hasInModel("tudo"))
        assertFalse(pt.hasInModel("xyzqwk"))

        pt.reset("")
        pt.explicit("A")
        assertFalse(pt.isAllCapsToken())
        pt.explicit("B")
        assertTrue(pt.isAllCapsToken())
        assertNull("Non-spatial taps yield no spatialDecision", pt.spatialDecision())

        pt.reset("")
        for (c in "voce") {
            val p = qwerty.centres.getValue(c)
            pt.letter(c.toString(), p.x, p.y, qwerty)
        }
        assertNotNull("Spatial taps yield spatialDecision", pt.spatialDecision())

        assertNull(pt.accentOnlyRevision("", null))
        assertNull(pt.accentOnlyRevision("a", null))
        assertNull(pt.accentOnlyRevision("d'agua", null))
        assertNull(pt.accentOnlyRevision("até", null))
        assertEquals("até", pt.accentOnlyRevision("ate", "vamos"))

        val keep = PendingKeep()
        keep.undone("obrigafo", "obrigafo", "pt", "vamos ", "vamos obrigafo")
        assertNull(keep.ended("wrong", "obrigafo", listOf("en", "pt")))
        keep.undone("obrigafo", "obrigafo", "pt", "vamos ", "vamos obrigafo")
        assertNull(keep.ended("vamos obrigafo", "other", listOf("en", "pt")))
        keep.undone("obrigafo", "obrigafo", "pt", "vamos ", "vamos obrigafo")
        assertNull(keep.ended("vamos obrigafo", "obrigafo", listOf("en", "de")))
        keep.undone("obrigafo", "obrigafo", "pt", "vamos ", "vamos obrigafo")
        assertEquals(PendingKeep.Kept("obrigafo", "pt", "vamos "), keep.ended("vamos obrigafo", "obrigafo", listOf("en", "pt")))
    }
}
