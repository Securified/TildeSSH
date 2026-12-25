package io.github.tildessh.core.terminal

/** The numbers of a CSI sequence. The instance is reused for the next one. */
internal class CsiParams {
    private val values = IntArray(MAX_COUNT)
    private val afterColon = BooleanArray(MAX_COUNT)

    private var full = false

    var count = 0
        private set

    /** 0 if missing. */
    operator fun get(i: Int) = if (i < count) values[i] else 0

    /** For counts and positions, where 0 and missing both mean 1. */
    fun atLeastOne(i: Int) = get(i).coerceAtLeast(1)

    /** The number belongs to the one before it, as in `38:5:1`. */
    fun isSub(i: Int) = i < count && afterColon[i]

    val hasSubs get() = (0 until count).any(::isSub)

    fun clear() {
        count = 0
    }

    fun digit(d: Int) {
        if (count == 0) next(colon = false)
        val last = count - 1
        if (!full) values[last] = (values[last] * 10 + d).coerceAtMost(MAX_VALUE)
    }

    fun separator(colon: Boolean) {
        if (count == 0) next(colon = false)
        next(colon)
    }

    private fun next(colon: Boolean) {
        full = count == MAX_COUNT
        if (full) return
        values[count] = 0
        afterColon[count++] = colon
    }

    companion object {
        const val MAX_COUNT = 32
        const val MAX_VALUE = 9_999
    }
}

internal interface EscapeHandler {
    fun print(codePoint: Int)

    /** A C0 control character other than ESC, CAN and SUB. */
    fun control(c: Char)

    /** [intermediate] is 0 if there is none and [MANY] if there are several. */
    fun escape(intermediate: Char, final: Char)

    /** [prefix] is one of `<=>?` or 0. */
    fun csi(prefix: Char, params: CsiParams, intermediate: Char, final: Char)

    companion object {
        const val MANY = '\uFFFF'
    }
}

/**
 * Splits terminal output into characters, controls and sequences. A sequence may be split over calls.
 *
 * OSC, DCS and the other string sequences are dropped, so nothing the server puts in one can be sent back
 * or shown. As in ECMA-48, ESC starts a new sequence and CAN or SUB abandons the current one.
 */
internal class EscapeParser(private val handler: EscapeHandler) {
    private enum class State { TEXT, ESCAPE, CSI, CSI_IGNORE, OSC, STRING, STRING_ESCAPE }

    private var state = State.TEXT
    private val params = CsiParams()
    private var prefix = NONE
    private var intermediate = NONE

    private var length = 0

    private var highSurrogate = NONE

    fun feed(text: CharSequence) {
        for (c in text) {
            val high = highSurrogate
            if (high != NONE) {
                highSurrogate = NONE
                if (c.isLowSurrogate()) {
                    handler.print(Character.toCodePoint(high, c))
                    continue
                }
                handler.print(REPLACEMENT)
            }
            step(c)
        }
    }

    fun reset() {
        state = State.TEXT
        highSurrogate = NONE
    }

    private fun step(c: Char) {
        when (state) {
            State.TEXT -> text(c)
            State.OSC, State.STRING -> string(c)
            // ESC \ ends the string. Any other sequence ends it too and starts at once.
            State.STRING_ESCAPE -> if (c == '\\') state = State.TEXT else {
                startEscape()
                step(c)
            }
            else -> when {
                c == CAN || c == SUB -> state = State.TEXT
                c == ESC -> startEscape()
                c < ' ' -> handler.control(c) // controls still act inside a sequence
                c == DEL -> Unit
                state == State.ESCAPE -> escape(c)
                state == State.CSI -> csi(c)
                c in '@'..'~' -> state = State.TEXT
            }
        }
    }

    private fun text(c: Char) {
        when {
            c in ' '..'~' -> handler.print(c.code)
            c == ESC -> startEscape()
            c == CAN || c == SUB || c in DEL..C1_END -> Unit
            c < ' ' -> handler.control(c)
            c.isHighSurrogate() -> highSurrogate = c
            c.isLowSurrogate() -> handler.print(REPLACEMENT)
            else -> handler.print(c.code)
        }
    }

    private fun string(c: Char) {
        when {
            c == BEL || c == CAN || c == SUB -> state = State.TEXT
            c == ESC -> state = State.STRING_ESCAPE
            // A title has no line breaks, so this is binary output and not a real OSC.
            state == State.OSC && (c == '\n' || c == '\r') -> {
                state = State.TEXT
                step(c)
            }
            ++length >= MAX_STRING -> state = State.TEXT
        }
    }

    private fun startEscape() {
        state = State.ESCAPE
        intermediate = NONE
    }

    private fun escape(c: Char) {
        length = 0
        when {
            c in ' '..'/' -> addIntermediate(c)
            c > '~' -> {
                state = State.TEXT
                step(c)
            }
            intermediate != NONE -> finishEscape(c)
            c == '[' -> {
                state = State.CSI
                prefix = NONE
                params.clear()
            }
            c == ']' -> state = State.OSC
            c == 'P' || c == 'X' || c == '^' || c == '_' -> state = State.STRING // DCS, SOS, PM, APC
            else -> finishEscape(c)
        }
    }

    private fun finishEscape(final: Char) {
        state = State.TEXT
        handler.escape(intermediate, final)
    }

    private fun csi(c: Char) {
        length++
        when (c) {
            in '@'..'~' -> {
                state = State.TEXT
                handler.csi(prefix, params, intermediate, c)
            }
            in ' '..'/' -> addIntermediate(c)
            in '<'..'?' -> if (length == 1) prefix = c else state = State.CSI_IGNORE
            in '0'..';' -> when {
                intermediate != NONE -> state = State.CSI_IGNORE
                c <= '9' -> params.digit(c - '0')
                else -> params.separator(colon = c == ':')
            }
            else -> state = State.CSI_IGNORE
        }
        if (length >= MAX_CSI && state == State.CSI) state = State.CSI_IGNORE
    }

    private fun addIntermediate(c: Char) {
        intermediate = if (intermediate == NONE) c else EscapeHandler.MANY
    }

    private companion object {
        const val NONE = '\u0000'
        const val BEL = '\u0007'
        const val CAN = '\u0018'
        const val SUB = '\u001A'
        const val ESC = '\u001B'
        const val DEL = '\u007F'
        const val C1_END = '\u009F'
        const val REPLACEMENT = 0xFFFD

        const val MAX_CSI = 256

        /** Without a limit, printing a binary file could hide all later output. */
        const val MAX_STRING = 1_048_576
    }
}
