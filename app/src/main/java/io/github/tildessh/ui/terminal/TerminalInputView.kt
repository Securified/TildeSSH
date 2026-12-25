package io.github.tildessh.ui.terminal

import android.content.Context
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import io.github.tildessh.core.terminal.TerminalKey
import io.github.tildessh.core.terminal.isPastedCommit

/**
 * An invisible view that owns the soft keyboard and sends every keystroke at once. The keyboard is
 * asked for a "visible password" field without suggestions or learning, to keep commands and hosts out
 * of its history.
 */
class TerminalInputView(context: Context) : View(context) {
    /** Typed text, with the hardware Ctrl/Alt held for it. */
    var onText: (text: String, ctrl: Boolean, alt: Boolean) -> Unit = { _, _, _ -> }

    /** Keys that aren't text, with the hardware Shift/Ctrl/Alt held for them. */
    var onKey: (key: TerminalKey, shift: Boolean, ctrl: Boolean, alt: Boolean) -> Unit = { _, _, _, _ -> }

    /** Text pasted by the keyboard, not yet made safe to send. */
    var onPaste: (text: String) -> Unit = {}

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    /** Whether to show the keyboard when the window gets the focus back. */
    var keyboardWanted = false

    private var showWhenFocused = false

    private var connection: Connection? = null

    /** A dead key's accent, waiting for the key it combines with. */
    private var pendingAccent = 0

    /**
     * False while the app is locked or the session has ended. The view then can't have focus, so a
     * hardware keyboard can't type into the session from behind the lock screen.
     */
    var acceptsInput = true
        set(value) {
            if (field == value) return
            field = value
            isFocusable = value
            isFocusableInTouchMode = value
            if (!value) {
                pendingAccent = 0
                hideKeyboard()
                clearFocus()
            }
        }

    fun showKeyboard() {
        if (!acceptsInput) return
        requestFocus()
        // Just after a dialog closes, this window may not have focus yet, and the keyboard can't attach until it does.
        if (hasWindowFocus()) {
            inputMethodManager().showSoftInput(this, 0)
        } else {
            showWhenFocused = true
        }
    }

    /** Keeps focus, so a hardware keyboard still types. */
    fun hideKeyboard() {
        showWhenFocused = false
        inputMethodManager().hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && (showWhenFocused || keyboardWanted) && acceptsInput) {
            showWhenFocused = false
            requestFocus()
            inputMethodManager().showSoftInput(this, 0)
        } else if (hasWindowFocus) {
            // Android can bring back a keyboard that isn't wanted any more, but only does so after this call.
            post { if (!keyboardWanted && !showWhenFocused) hideKeyboard() }
        }
    }

    /** Without this, a word still being composed would go to the session switched to. */
    fun dropComposingText() {
        val composing = connection?.editable
        if (composing.isNullOrEmpty()) return
        composing.clear() // first, since restarting sends what is there
        inputMethodManager().restartInput(this)
    }

    private fun inputMethodManager() = context.getSystemService(InputMethodManager::class.java)

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_ACTION_NONE
        return Connection().also { connection = it }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = handleKey(event) || super.onKeyDown(keyCode, event)

    /** Hardware keys and keys the IME sends as events. True if consumed. */
    private fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val ctrl = event.isCtrlPressed
        terminalKey(event.keyCode)?.let {
            pendingAccent = 0
            onKey(it, event.isShiftPressed, ctrl, event.isAltPressed)
            return true
        }
        val typed = typedKey(event.metaState, event::getUnicodeChar)
        var unicode = typed.unicode
        if (unicode == 0) return false
        if (unicode and KeyCharacterMap.COMBINING_ACCENT != 0) {
            pendingAccent = unicode and KeyCharacterMap.COMBINING_ACCENT_MASK
            return true
        }
        if (pendingAccent != 0) {
            val composed = KeyCharacterMap.getDeadChar(pendingAccent, unicode)
            if (composed != 0) unicode = composed
            pendingAccent = 0
        }
        onText(String(Character.toChars(unicode)), ctrl, typed.alt)
        return true
    }

    private inner class Connection : BaseInputConnection(this, true) {
        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            // The commit replaces anything still composing.
            val composing = editable?.toString().orEmpty()
            editable?.clear()
            val s = text.toString()
            when {
                s.isEmpty() -> Unit
                isPastedCommit(s, composing) -> onPaste(s)
                else -> onText(s.replace('\n', '\r'), false, false)
            }
            return true
        }

        // Some keyboards compose despite the no-suggestions flag. Send the word when it's done.
        override fun finishComposingText(): Boolean {
            val pending = editable?.toString().orEmpty()
            super.finishComposingText()
            editable?.clear()
            if (pending.isNotEmpty()) onText(pending, false, false)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val composing = editable?.length ?: 0
            if (composing > 0) return super.deleteSurroundingText(beforeLength, afterLength)
            repeat(beforeLength) { onKey(TerminalKey.BACKSPACE, false, false, false) }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean = handleKey(event) || super.sendKeyEvent(event)
    }
}

/** [unicode] is 0 if the key types nothing. */
internal data class TypedKey(val unicode: Int, val alt: Boolean)

/** Right Alt is AltGr where the layout has its own character for it, as many do for @ and |. */
internal fun typedKey(metaState: Int, layout: (metaState: Int) -> Int): TypedKey {
    val withoutCtrl = metaState and KeyEvent.META_CTRL_MASK.inv()
    val plain = layout(withoutCtrl and KeyEvent.META_ALT_MASK.inv())
    if (metaState and KeyEvent.META_ALT_RIGHT_ON != 0) {
        val altGr = layout(withoutCtrl and KeyEvent.META_ALT_LEFT_ON.inv())
        if (altGr != 0 && altGr != plain) return TypedKey(altGr, alt = metaState and KeyEvent.META_ALT_LEFT_ON != 0)
    }
    return TypedKey(plain, alt = metaState and KeyEvent.META_ALT_ON != 0)
}

/** Null for a key that types a character. */
internal fun terminalKey(keyCode: Int): TerminalKey? = when (keyCode) {
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalKey.ENTER
    KeyEvent.KEYCODE_DEL -> TerminalKey.BACKSPACE
    KeyEvent.KEYCODE_FORWARD_DEL -> TerminalKey.DELETE
    KeyEvent.KEYCODE_TAB -> TerminalKey.TAB
    KeyEvent.KEYCODE_ESCAPE -> TerminalKey.ESCAPE
    KeyEvent.KEYCODE_DPAD_UP -> TerminalKey.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> TerminalKey.DOWN
    KeyEvent.KEYCODE_DPAD_LEFT -> TerminalKey.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> TerminalKey.RIGHT
    KeyEvent.KEYCODE_MOVE_HOME -> TerminalKey.HOME
    KeyEvent.KEYCODE_MOVE_END -> TerminalKey.END
    KeyEvent.KEYCODE_PAGE_UP -> TerminalKey.PAGE_UP
    KeyEvent.KEYCODE_PAGE_DOWN -> TerminalKey.PAGE_DOWN
    else -> null
}
