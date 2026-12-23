package ly.anoma.hex

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import ly.anoma.hex.speech.Spoken
import ly.anoma.hex.typing.TypingLanguages
import ly.anoma.hex.typing.TypingPreferences

@Composable
internal fun MultilingualTypingRows(
    typing: TypingPreferences,
    revision: Int,
    primary: Spoken?,
    systemLocales: List<String>,
    openLanguages: () -> Unit,
) {
    val on = remember(revision) { typing.multilingualTyping }
    val adapt = remember(revision) { typing.adaptKeyboardLayout }
    val selected = remember(revision, primary, systemLocales) {
        TypingLanguages.selected(typing.typingLanguagesSaved, primary, systemLocales)
    }
    val separator = stringResource(R.string.language_list_separator)
    val summary = selected.joinToString(separator) { it.label }
    Toggle(
        stringResource(R.string.multilingual_typing),
        stringResource(R.string.multilingual_typing_detail),
        on,
        noteLines = Int.MAX_VALUE,
    ) {
        typing.multilingualTyping = it
    }
    if (!on) return
    Rule()
    Entry(
        stringResource(R.string.typing_languages),
        summary,
        action = openLanguages,
        noteLines = 2,
    )
    Rule()
    Toggle(
        stringResource(R.string.adapt_keyboard_layout),
        stringResource(R.string.adapt_keyboard_layout_detail),
        adapt,
        noteLines = Int.MAX_VALUE,
    ) {
        typing.adaptKeyboardLayout = it
    }
}

@Composable
internal fun TypingLanguagesPage(
    typing: TypingPreferences,
    revision: Int,
    primary: Spoken?,
    systemLocales: List<String>,
) {
    val selected = remember(revision, primary, systemLocales) {
        TypingLanguages.selected(typing.typingLanguagesSaved, primary, systemLocales)
    }
    Label(
        stringResource(R.string.typing_languages_detail, TypingLanguages.MAX_LANGUAGES),
        muted = true,
        size = 14,
        lines = Int.MAX_VALUE,
        mod = Modifier.padding(horizontal = 4.dp),
    )
    Card {
        TypingLanguages.supported.forEachIndexed { i, language ->
            if (i != 0) Rule()
            val chosen = language in selected
            Entry(
                language.label,
                value = if (chosen) "✓" else "",
                action = {
                    val updated = TypingLanguages.toggle(selected, language)
                    typing.typingLanguagesSaved = TypingLanguages.encode(updated)
                },
            )
        }
    }
}
