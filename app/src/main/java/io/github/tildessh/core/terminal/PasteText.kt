package io.github.tildessh.core.terminal

private const val PASTE_START = "\u001B[200~"
private const val PASTE_END = "\u001B[201~"

private const val PREVIEW_LINES = 500
private const val PREVIEW_LENGTH = 10_000

/** A long enough blank would push the rest of a line out of sight. */
private val LongBlank = Regex("[\\p{Zs}\\t]{17,}")

/**
 * Removes control characters except TAB and line breaks, so pasted text can't press keys the user didn't
 * see. Paste markers are removed whole, or part of one would be left as text.
 */
fun cleanPastedText(s: String): String =
    s.replace(PASTE_START, "").replace(PASTE_END, "")
        .replace("\r\n", "\n").replace('\r', '\n')
        .filterNot { it != '\n' && it != '\t' && isControl(it) }

fun encodePaste(clean: String, bracketed: Boolean): String {
    val text = clean.replace('\n', '\r')
    return if (bracketed) PASTE_START + text + PASTE_END else text
}

/**
 * Whether text the keyboard committed at once, such as from its clipboard strip, needs the paste rules.
 * Enter, a lone control character or a single word finished with Enter is typing.
 */
fun isPastedCommit(text: String, composing: String): Boolean {
    val finished = text.removeSuffix("\n").removeSuffix("\r")
    val typed = if (composing.isNotEmpty() && (finished == composing || finished.none(Char::isWhitespace))) finished else text
    return typed.length > 1 && typed.any(::isControl) && typed.any { it != '\n' && it != '\r' }
}

/** [lineCount] leaves out a final line break. [complete] is false if [lines] stop early. */
class PastePreview(val lineCount: Int, val lines: List<String>, val complete: Boolean)

/**
 * Lines aren't shortened. Invisible characters, such as joiners and bidi overrides, show as U+FFFD, and a
 * long run of blanks as what [longBlank] returns for its length.
 */
fun previewPaste(clean: String, longBlank: (length: Int) -> String): PastePreview {
    val visible = buildString {
        clean.removeSuffix("\n").codePoints().forEach { appendCodePoint(if (isHidden(it)) 0xFFFD else it) }
    }.replace(LongBlank) { longBlank(it.value.length) }
    val lineCount = visible.count { it == '\n' } + 1
    return PastePreview(
        lineCount,
        lines = visible.take(PREVIEW_LENGTH).split('\n').take(PREVIEW_LINES),
        complete = visible.length <= PREVIEW_LENGTH && lineCount <= PREVIEW_LINES,
    )
}

private fun isControl(c: Char) = c < ' ' || c in '\u007F'..'\u009F'

/** Includes marks that only change how a neighbor looks, but not accents, which show. */
private fun isHidden(c: Int) = when (c) {
    0x034F, 0x17B4, 0x17B5, in 0x180B..0x180F, in 0xFE00..0xFE0F -> true
    else -> drawsNothing(c) || Character.getType(c) == Character.FORMAT.toInt()
}
