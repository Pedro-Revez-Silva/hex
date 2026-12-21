package ly.anoma.hex.typing

import java.io.File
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
}
