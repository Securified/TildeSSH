package io.github.tildessh.security

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

class AppClipboard(context: Context) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)

    fun copy(text: String) = clipboard.setPrimaryClip(ClipData.newPlainText("", text))

    /** Does nothing if the clipboard holds something else by now. */
    fun clearPasted(pasted: CharArray) {
        val text = clipboard.primaryClip?.getItemAt(0)?.text ?: return
        if (sameIgnoringWhitespace(text, pasted)) clipboard.clearPrimaryClip()
    }
}

/** Text fields may change line breaks. */
internal fun sameIgnoringWhitespace(a: CharSequence, b: CharArray): Boolean {
    var j = 0
    for (c in a) {
        if (c.isWhitespace()) continue
        while (j < b.size && b[j].isWhitespace()) j++
        if (j == b.size || b[j++] != c) return false
    }
    while (j < b.size && b[j].isWhitespace()) j++
    return j == b.size
}
