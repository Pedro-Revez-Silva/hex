package ly.anoma.hex.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
import ly.anoma.hex.speech.Spoken
import ly.anoma.hex.typing.KeyGrid
import ly.anoma.hex.typing.KeyPoint
import ly.anoma.hex.typing.SpatialDecoder
import ly.anoma.hex.typing.Suggestion
import ly.anoma.hex.typing.TypingModel
import ly.anoma.hex.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MultilingualKeyboardEngineTest {
    private class MemoryPrefs : SharedPreferences {
        private val map = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val edits = HashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) edits[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) edits[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) edits[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) edits[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) edits[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) edits[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                removals.forEach(map::remove)
                map.putAll(edits)
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private class FakeEditor : KeyboardTextTarget {
        val text = StringBuilder()
        var cursor = 0
        var beforeCalls = 0
        var beforeOverride: String? = null
        var useBeforeOverride = false
        override val connected = true
        override fun before(length: Int): String? {
            beforeCalls++
            return if (useBeforeOverride) beforeOverride else text.substring(0, cursor).takeLast(length)
        }
        override fun after(length: Int) = text.substring(cursor, minOf(text.length, cursor + length))
        override fun selected() = ""
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String): Boolean {
            this.text.insert(cursor, text)
            cursor += text.length
            return true
        }
        override fun compose(text: String): Boolean = commit(text)
        override fun finishComposing() {}
        override fun deleteBefore(length: Int): Boolean {
            val lo = (cursor - length).coerceAtLeast(0)
            text.delete(lo, cursor)
            cursor = lo
            return true
        }
        override fun deleteCodePointsBefore(count: Int): Boolean = deleteBefore(count)
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean {
            cursor = start.coerceIn(0, text.length)
            return true
        }
        override fun performEditorAction(id: Int) = false
        override fun defaultEditorAction() = false
        override fun sendKey(code: Int) {}
    }

    private val qwerty = KeyGrid(buildMap {
        for ((row, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex()) {
            for ((i, c) in letters.withIndex()) {
                put(c, KeyPoint(201 + (i - (letters.length - 1) / 2.0) * 39.5, 66.5 + 56 * row))
            }
        }
    }, 39.5, 56.0)

    private fun engine(
        editor: FakeEditor,
        adaptLayout: Boolean = false,
        learnWords: Boolean = false,
        onLearn: ((String, String) -> Unit)? = null,
        activeLanguages: () -> List<String>,
    ): Triple<KeyboardEngine, ArrayList<List<Suggestion>>, ArrayList<KeyboardPage>> {
        val prefs = TypingPreferences(MemoryPrefs()).apply {
            adaptKeyboardLayout = adaptLayout
            this.learnWords = learnWords
        }
        val models = File("src/main/assets/typing")
        val shown = ArrayList<List<Suggestion>>()
        val pages = ArrayList<KeyboardPage>()
        val eng = KeyboardEngine(
            target = editor,
            feedback = prefs,
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { code -> SpatialDecoder(TypingModel.file(File(models, "$code.hextm"), code)) },
            clock = { 10_000L },
            main = null,
            learnWord = onLearn,
            typingLanguages = activeLanguages,
        )
        eng.surface = object : KeyboardSurface {
            override fun showPage(page: KeyboardPage) { pages.add(page) }
            override fun suggestions(items: List<Suggestion>) { shown.add(items) }
            override fun shown(slots: List<Suggestion?>) { shown.add(slots.filterNotNull()) }
            override fun undoDictation(available: Boolean) {}
        }
        val info = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            initialSelStart = 0
            initialSelEnd = 0
        }
        eng.startInput(info)
        eng.configureTyping()
        return Triple(eng, shown, pages)
    }

    private fun KeyboardEngine.typeToken(word: String) {
        for (c in word) {
            val p = qwerty.centres.getValue(c.lowercaseChar())
            letter(c.toString(), p.x, p.y, qwerty)
        }
    }

    @Test fun keyboardEngineSwitchesAutomaticallyBetweenPortugueseAndEnglishAcrossBlankLine() {
        val editor = FakeEditor()
        val (eng, _, _) = engine(editor) { listOf("en", "pt") }

        for (w in listOf("bom", "dia", "voce", "nao", "vai", "amanha")) {
            eng.typeToken(w)
            eng.space()
        }
        assertTrue("Portuguese paragraph fixed: ${editor.text}", editor.text.toString().contains("você não vai amanhã"))

        eng.enter()
        eng.enter()

        for (w in listOf("hello", "how", "are", "you", "dont", "worry")) {
            eng.typeToken(w)
            eng.space()
        }
        val full = editor.text.toString()
        assertTrue("Second paragraph switched to English: $full", full.endsWith("hello how are you don't worry "))
    }

    @Test fun undoAfterMultilingualAutocorrectionRestoresOriginalTypedWord() {
        val editor = FakeEditor()
        val (eng, _, _) = engine(editor) { listOf("en", "pt") }

        eng.typeToken("bom")
        eng.space()
        eng.typeToken("voce")
        eng.space()
        assertEquals("bom você ", editor.text.toString())

        eng.delete()
        assertEquals("bom voce", editor.text.toString())
    }

    @Test fun labOffKeepsSingleLanguageBehavior() {
        val editor = FakeEditor()
        val (eng, _, _) = engine(editor) { emptyList() }

        eng.typeToken("voce")
        eng.space()
        assertTrue("Single-language English does not restore Portuguese accent: ${editor.text}", !editor.text.toString().contains("você"))
    }

    @Test fun adaptKeyboardLayoutSwitchesBetweenGermanAndEnglishAutomatically() {
        val editor = FakeEditor()
        val (eng, _, pages) = engine(editor, adaptLayout = true) { listOf("en", "de") }
        assertEquals(Spoken.English, pages.last().language)

        eng.typeToken("ich")
        eng.space()
        assertEquals(Spoken.German, pages.last().language)

        eng.enter()
        eng.enter()
        assertEquals(Spoken.English, pages.last().language)

        eng.typeToken("danke")
        eng.space()
        assertEquals(Spoken.German, pages.last().language)

        eng.typeToken("hello")
        eng.space()
        eng.typeToken("tomorrow")
        eng.space()
        assertEquals("text=${editor.text}", Spoken.English, pages.last().language)
    }

    @Test fun adaptKeyboardLayoutOffKeepsBaseLayout() {
        val editor = FakeEditor()
        val (eng, _, pages) = engine(editor, adaptLayout = false) { listOf("en", "de") }
        assertEquals(Spoken.English, pages.last().language)

        eng.typeToken("ich")
        eng.space()
        eng.typeToken("danke")
        eng.space()
        assertEquals(Spoken.English, pages.last().language)
    }

    @Test fun transientEmptyReadOnSelectionUpdateDoesNotResetAdaptedLayout() {
        val editor = FakeEditor()
        val (eng, _, pages) = engine(editor, adaptLayout = true) { listOf("en", "pt", "de") }
        eng.typeToken("Guten")
        eng.space()
        assertEquals(Spoken.German, pages.last().language)

        editor.useBeforeOverride = true
        editor.beforeOverride = ""
        eng.updateSelection(5, 5, 6, 6)
        assertEquals(Spoken.German, pages.last().language)

        editor.beforeOverride = null
        eng.updateSelection(6, 6, 7, 7)
        assertEquals(Spoken.German, pages.last().language)

        editor.useBeforeOverride = false
        editor.text.clear()
        editor.cursor = 0
        eng.updateSelection(7, 7, 0, 0)
        assertEquals(Spoken.English, pages.last().language)
    }

    @Test fun typingPreferencesDefaultsAndRoundTripForMultilingualKeys() {
        val prefs = TypingPreferences(MemoryPrefs())
        assertEquals(false, prefs.multilingualTyping)
        assertEquals(null, prefs.typingLanguagesSaved)
        assertEquals(false, prefs.adaptKeyboardLayout)

        prefs.multilingualTyping = true
        prefs.typingLanguagesSaved = "en,pt,de"
        prefs.adaptKeyboardLayout = true
        assertEquals(true, prefs.multilingualTyping)
        assertEquals("en,pt,de", prefs.typingLanguagesSaved)
        assertEquals(true, prefs.adaptKeyboardLayout)
    }

    @Test fun multilingualSwipeThroughEngineCommitsWinningLanguageAndAdaptsLayout() {
        val editor = FakeEditor()
        val (eng, _, pages) = engine(editor, adaptLayout = true) { listOf("en", "de") }
        val swipe = eng.beginSwipe()
        assertTrue("Multilingual swipe session opened", swipe != null)

        val pts = ArrayList<KeyPoint>()
        val word = "danke"
        for (i in 0 until word.length - 1) {
            val a = qwerty.centres.getValue(word[i])
            val b = qwerty.centres.getValue(word[i + 1])
            for (s in 0 until 6) {
                val t = s / 6.0
                pts.add(KeyPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t))
            }
        }
        pts.add(qwerty.centres.getValue(word.last()))
        val xs = DoubleArray(pts.size) { pts[it].x }
        val ys = DoubleArray(pts.size) { pts[it].y }
        val result = swipe!!.source.read(xs, ys, null, pts.size, qwerty, swipe.previous, 8)
        assertEquals("danke", result.readings.firstOrNull())
        assertEquals("de", result.languages["danke"])

        eng.swipePreview(result.readings, result.languages)
        eng.endSwipe(result.readings, result.languages)
        assertEquals("danke", editor.text.toString().lowercase())
        assertEquals(Spoken.German, pages.last().language)
    }

    @Test fun midWordDeletePopsMultilingualWordAndAllowsRecovery() {
        val editor = FakeEditor()
        val (eng, _, _) = engine(editor) { listOf("en", "pt") }

        eng.typeToken("bom")
        eng.space()
        eng.typeToken("vocx")
        val beforeDel = editor.cursor
        eng.delete()
        eng.updateSelection(beforeDel, beforeDel, editor.cursor, editor.cursor)
        eng.typeToken("e")
        eng.space()
        assertEquals("bom você ", editor.text.toString())
    }

    @Test fun movingCursorToAnotherParagraphUpdatesAdaptedLayout() {
        val editor = FakeEditor()
        val (eng, _, pages) = engine(editor, adaptLayout = true) { listOf("en", "de") }

        eng.typeToken("ich")
        eng.space()
        eng.typeToken("danke")
        eng.space()
        val deCaret = editor.cursor
        assertEquals(Spoken.German, pages.last().language)

        editor.text.insert(0, "hello world \n\n")
        val enCaret = 12
        editor.cursor = enCaret
        eng.updateSelection(deCaret, deCaret, enCaret, enCaret)
        assertEquals(Spoken.English, pages.last().language)

        val editorOff = FakeEditor()
        val (engOff, _, _) = engine(editorOff, adaptLayout = false) { listOf("en", "de") }
        engOff.typeToken("ich")
        engOff.space()
        val caretOff = editorOff.cursor
        val callsBefore = editorOff.beforeCalls
        engOff.updateSelection(caretOff, caretOff, 0, 0)
        assertEquals(callsBefore, editorOff.beforeCalls)
    }

    @Test fun deferredPageHoldsLayoutRebuildWhileGestureActiveAndFlushesOnRelease() {
        val gate = DeferredPage()
        val en = KeyboardPage(Spoken.English, symbols = false, more = false, shifted = false, locked = false, enter = EnterKey(null, 0))
        val de = KeyboardPage(Spoken.German, symbols = false, more = false, shifted = false, locked = false, enter = EnterKey(null, 0))
        val pt = KeyboardPage(Spoken.Portuguese, symbols = false, more = false, shifted = false, locked = false, enter = EnterKey(null, 0))
        val sym = KeyboardPage(Spoken.English, symbols = true, more = false, shifted = false, locked = false, enter = EnterKey(null, 0))

        assertEquals(en, gate.accept(en, en, touchBusy = false, emojiPanelOpen = false))
        assertEquals(null, gate.pending)

        assertEquals(null, gate.accept(en, de, touchBusy = true, emojiPanelOpen = false))
        assertEquals(de, gate.pending)
        assertEquals(null, gate.accept(en, pt, touchBusy = true, emojiPanelOpen = false))
        assertEquals(pt, gate.pending)
        assertEquals(null, gate.take(touchBusy = true, emojiPanelOpen = false))
        assertEquals(pt, gate.pending)

        assertEquals(pt, gate.take(touchBusy = false, emojiPanelOpen = false))
        assertEquals(null, gate.pending)
        assertEquals(null, gate.take(touchBusy = false, emojiPanelOpen = false))

        assertEquals(null, gate.accept(en, de, touchBusy = false, emojiPanelOpen = true))
        assertEquals(de, gate.pending)
        assertEquals(null, gate.take(touchBusy = false, emojiPanelOpen = true))
        assertEquals(de, gate.take(touchBusy = false, emojiPanelOpen = false))
        assertEquals(null, gate.pending)

        assertEquals(null, gate.accept(en, de, touchBusy = false, emojiPanelOpen = true))
        assertEquals(sym, gate.accept(en, sym, touchBusy = false, emojiPanelOpen = true))
        assertEquals(null, gate.pending)

        assertEquals(null, gate.accept(en, de, touchBusy = true, emojiPanelOpen = false))
        gate.clear()
        assertEquals(null, gate.pending)
    }

    @Test fun adaptKeyboardLayoutDoesNotSwitchMidWord() {
        val editor = FakeEditor()
        val (eng, _, pages) = engine(editor, adaptLayout = true) { listOf("en", "de") }
        eng.typeToken("the")
        eng.space()
        assertEquals(Spoken.English, pages.last().language)

        val beforeDel1 = editor.cursor
        eng.delete()
        eng.updateSelection(beforeDel1, beforeDel1, editor.cursor, editor.cursor)
        val beforeDel2 = editor.cursor
        eng.delete()
        eng.updateSelection(beforeDel2, beforeDel2, editor.cursor, editor.cursor)
        assertEquals("th", editor.text.toString())
        assertEquals(Spoken.English, pages.last().language)

        val editorFr = FakeEditor()
        val (engFr, _, pagesFr) = engine(editorFr, adaptLayout = true) { listOf("en", "fr") }
        editorFr.text.append("bonj")
        editorFr.cursor = 4
        engFr.updateSelection(0, 0, 4, 4)
        engFr.typeToken("our")
        engFr.updateSelection(4, 4, editorFr.cursor, editorFr.cursor)
        assertEquals("bonjour", editorFr.text.toString())
        assertEquals(Spoken.English, pagesFr.last().language)

        engFr.space()
        assertEquals(Spoken.French, pagesFr.last().language)
    }

    @Test fun learnNewWordsLearnsUndoneCorrectionFromNonPrimaryLanguage() {
        val editor = FakeEditor()
        val learned = ArrayList<Pair<String, String>>()
        val (eng, _, _) = engine(
            editor = editor,
            learnWords = true,
            onLearn = { word, lang -> learned.add(word to lang) },
        ) { listOf("en", "pt") }

        for (w in listOf("tudo", "bem", "vamos", "obrigafo")) {
            eng.typeToken(w)
            eng.space()
        }
        assertTrue("Portuguese fixed obrigafo: ${editor.text}", editor.text.toString().endsWith("obrigado "))

        eng.delete()
        assertTrue("Delete undid correction: ${editor.text}", editor.text.toString().endsWith("obrigafo"))

        eng.space()
        assertEquals(listOf("obrigafo" to "pt"), learned)
    }

    @Test fun reopeningInputAfterDraftWithoutTrailingSpaceKeepsAdaptedLayout() {
        val editor = FakeEditor()
        editor.text.append("ich komme morg")
        editor.cursor = editor.text.length
        val (eng, _, pages) = engine(editor, adaptLayout = true) { listOf("en", "de") }
        assertEquals(Spoken.German, pages.last().language)

        editor.text.append("en")
        editor.cursor = editor.text.length
        eng.configureTyping()
        assertEquals(Spoken.German, pages.last().language)
    }
}
