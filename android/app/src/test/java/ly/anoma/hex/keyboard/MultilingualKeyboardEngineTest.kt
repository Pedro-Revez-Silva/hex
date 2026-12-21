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
        var beforeOverride: String? = null
        var useBeforeOverride = false
        override val connected = true
        override fun before(length: Int) = if (useBeforeOverride) beforeOverride else text.substring(0, cursor).takeLast(length)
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
        activeLanguages: () -> List<String>,
    ): Triple<KeyboardEngine, ArrayList<List<Suggestion>>, ArrayList<KeyboardPage>> {
        val prefs = TypingPreferences(MemoryPrefs()).apply { adaptKeyboardLayout = adaptLayout }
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
    }
}
