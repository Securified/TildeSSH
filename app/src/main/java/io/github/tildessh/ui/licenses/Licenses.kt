package io.github.tildessh.ui.licenses

/** [notice] is the component's NOTICE file, if it has one. */
data class LicensedComponent(
    val name: String,
    val version: String?,
    val license: String,
    val copyrights: List<String>,
    val notice: String?,
    val text: String,
)

private const val BLOCK = "@@ "
private const val COMPONENT = "component "
private const val TEXT = "text "

/** Parses `res/raw/third_party_licenses.txt`, whose header describes the format. Throws if it is malformed. */
fun parseLicenses(source: String): List<LicensedComponent> {
    val blocks = mutableListOf<Pair<String, MutableList<String>>>()
    for (line in source.lines()) {
        when {
            line.startsWith(BLOCK) -> blocks += line.removePrefix(BLOCK) to mutableListOf<String>()
            blocks.isNotEmpty() -> blocks.last().second += line
        }
    }
    val texts = blocks.filter { it.first.startsWith(TEXT) }
        .associate { (title, lines) -> title.removePrefix(TEXT).trim() to lines.trimBlankLines() }
    return blocks.filter { it.first.startsWith(COMPONENT) }.map { (title, lines) ->
        val name = title.removePrefix(COMPONENT).trim()
        val headerEnd = lines.indexOfFirst { it.isBlank() }.takeIf { it >= 0 } ?: lines.size
        val fields = lines.subList(0, headerEnd).map { line ->
            val key = line.substringBefore(':', missingDelimiterValue = "")
            require(key.isNotEmpty()) { "$name: expected \"key: value\", got \"$line\"" }
            key.trim() to line.substringAfter(':').trim()
        }
        val unknown = fields.map { it.first } - KEYS
        require(unknown.isEmpty()) { "$name: unknown keys $unknown" }
        fun single(key: String): String? {
            val values = fields.filter { it.first == key }
            require(values.size <= 1) { "$name: more than one $key" }
            return values.firstOrNull()?.second
        }
        val textId = requireNotNull(single("text")) { "$name: no text" }
        LicensedComponent(
            name = name,
            version = single("version"),
            license = requireNotNull(single("license")) { "$name: no license" },
            copyrights = fields.filter { it.first == "copyright" }.map { it.second },
            notice = lines.subList(headerEnd, lines.size).trimBlankLines().ifEmpty { null },
            text = requireNotNull(texts[textId]) { "$name: no text block \"$textId\"" },
        )
    }
}

private val KEYS = setOf("version", "license", "copyright", "text")

private fun List<String>.trimBlankLines(): String =
    dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }.joinToString("\n")

/** "1.", "(a)", "a)", "(iii)", "*" or "-" followed by a space. */
private val LIST_ITEM = Regex("""^(\d{1,2}\.|\([a-z0-9]{1,4}\)|[a-z]\)|[*-])\s""")

/** Deeper than any body text in the bundled licenses. */
private const val CENTERED_INDENT = 16

/**
 * Joins hard-wrapped lines into paragraphs. Blank lines, list items and centered titles start a new
 * one. Copyright lines and lines after an address keep their line break.
 */
fun paragraphs(text: String): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) result += current.toString()
        current.clear()
    }
    for (line in text.lines()) {
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() || trimmed.none { it.isLetterOrDigit() } -> flush()
            line.indexOfFirst { !it.isWhitespace() } >= CENTERED_INDENT -> {
                flush()
                result += trimmed
            }
            else -> {
                // The GPL wraps "...under section" / "7.  This requirement...", which isn't a list item.
                if (LIST_ITEM.containsMatchIn(trimmed) && (current.isEmpty() || current.last() in ".:;")) flush()
                if (current.isNotEmpty()) {
                    current.append(if (current.endsWith('>') || trimmed.startsWith("Copyright")) '\n' else ' ')
                }
                current.append(trimmed)
            }
        }
    }
    flush()
    return result
}
