package io.github.tildessh.ui.terminal

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import io.github.tildessh.R
import io.github.tildessh.core.terminal.PastePreview
import io.github.tildessh.core.terminal.previewPaste
import io.github.tildessh.ui.CancelButton
import io.github.tildessh.ui.ConfirmButton
import io.github.tildessh.ui.DialogBody
import io.github.tildessh.ui.HideOverlays
import io.github.tildessh.ui.TildeDialog

/** Asks before a paste whose line breaks the server would take as Enter. */
@Composable
internal fun PasteDialog(text: String, onPaste: () -> Unit, onDismiss: () -> Unit) {
    val resources = LocalResources.current
    val preview = remember(text, resources) {
        previewPaste(text) { resources.getQuantityString(R.plurals.terminal_paste_spaces, it, it) }
    }
    val numberColor = MaterialTheme.colorScheme.primary
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.terminal_paste_title, preview.lineCount, preview.lineCount)) },
        text = {
            DialogBody {
                Text(stringResource(R.string.terminal_paste_body))
                if (!preview.complete) Text(stringResource(R.string.terminal_paste_cut), color = MaterialTheme.colorScheme.error)
                Text(
                    remember(preview, numberColor) { numbered(preview, numberColor) },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        textDirection = TextDirection.Ltr,
                        // Wrapped text is indented past the number, so it can't pass for a line of its own.
                        textIndent = TextIndent(restLine = (MONOSPACE_ADVANCE * (numberWidth(preview) + 1)).em),
                    ),
                )
            }
        },
        confirmButton = {
            HideOverlays()
            ConfirmButton(stringResource(R.string.action_paste), onPaste)
        },
        dismissButton = { CancelButton(onDismiss) },
    )
}

private fun numbered(preview: PastePreview, color: Color): AnnotatedString = buildAnnotatedString {
    preview.lines.forEachIndexed { i, line ->
        if (i > 0) append('\n')
        withStyle(SpanStyle(color)) { append("${i + 1}".padStart(numberWidth(preview))) }
        append(" $line")
    }
    if (!preview.complete) append('…')
}

private fun numberWidth(preview: PastePreview) = "${preview.lines.size}".length

/** A character's width in Android's monospace font, as a part of the font size. */
private const val MONOSPACE_ADVANCE = 0.6f
