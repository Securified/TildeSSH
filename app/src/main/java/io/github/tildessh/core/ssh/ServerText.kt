package io.github.tildessh.core.ssh

/* Server text shown in the app's own dialogs can be of any length and change the text direction. */

private val UNPRINTABLE = Regex("""[\s\p{Cc}\p{Cf}\p{Zl}\p{Zp}]+""")
private const val MAX_LINE = 200
private const val MAX_QUESTION = 1_000

internal fun plainLine(text: String): String = text.replace(UNPRINTABLE, " ").trim().cutTo(MAX_LINE)

/** Keeps line breaks, since some questions list the possible answers. */
internal fun plainLines(text: String): String =
    text.lines().joinToString("\n") { it.replace(UNPRINTABLE, " ").trim() }.trim().cutTo(MAX_QUESTION)

private fun String.cutTo(max: Int) = if (length > max) take(max) + "…" else this
