package io.github.tildessh.core.terminal

/**
 * How a cell looks, packed so a row can keep its styles in a LongArray. 0 is the default style.
 *
 * Bits 0-24 are the text color and 25-49 the background, both as in [CellColor]. The flags from bit 50 up
 * are listed below. Whoever draws the cell applies [inverse], [dim] and [hidden].
 */
@JvmInline
value class CellStyle(val bits: Long) {
    val foreground: CellColor get() = CellColor((bits and COLOR_MASK).toInt())
    val background: CellColor get() = CellColor((bits shr BACKGROUND_SHIFT and COLOR_MASK).toInt())
    val bold: Boolean get() = bits and BOLD != 0L
    val dim: Boolean get() = bits and DIM != 0L
    val italic: Boolean get() = bits and ITALIC != 0L
    val underline: Boolean get() = bits and UNDERLINE != 0L
    val inverse: Boolean get() = bits and INVERSE != 0L

    /** The text must not be drawn, read out or copied. The background still shows. */
    val hidden: Boolean get() = bits and HIDDEN != 0L
    val strikethrough: Boolean get() = bits and STRIKETHROUGH != 0L

    internal fun with(flag: Long) = CellStyle(bits or flag)

    internal fun without(flags: Long) = CellStyle(bits and flags.inv())

    internal fun withForeground(color: CellColor) = CellStyle(bits and COLOR_MASK.inv() or color.bits.toLong())

    internal fun withBackground(color: CellColor) =
        CellStyle(bits and (COLOR_MASK shl BACKGROUND_SHIFT).inv() or (color.bits.toLong() shl BACKGROUND_SHIFT))

    internal val erased: CellStyle get() = CellStyle(bits and (COLOR_MASK shl BACKGROUND_SHIFT))

    companion object {
        val DEFAULT = CellStyle(0)

        private const val COLOR_MASK = 0x1FF_FFFFL
        private const val BACKGROUND_SHIFT = 25
        internal const val BOLD = 1L shl 50
        internal const val DIM = 1L shl 51
        internal const val ITALIC = 1L shl 52
        internal const val UNDERLINE = 1L shl 53
        internal const val INVERSE = 1L shl 54
        internal const val HIDDEN = 1L shl 55
        internal const val STRIKETHROUGH = 1L shl 56
    }
}

/**
 * A color in 25 bits: 0 is the theme's default, 1-256 is palette color 0-255, and with bit 24 set the low
 * 24 bits are 0xRRGGBB.
 */
@JvmInline
value class CellColor(val bits: Int) {
    val isDefault: Boolean get() = bits == 0
    val isRgb: Boolean get() = bits and RGB != 0

    /** Only valid if neither [isDefault] nor [isRgb]. */
    val index: Int get() = bits - 1

    val rgb: Int get() = bits and 0xFF_FFFF

    internal companion object {
        private const val RGB = 1 shl 24
        val DEFAULT = CellColor(0)

        fun palette(index: Int) = CellColor(index + 1)

        fun rgb(red: Int, green: Int, blue: Int) = CellColor(RGB or (red shl 16) or (green shl 8) or blue)
    }
}
