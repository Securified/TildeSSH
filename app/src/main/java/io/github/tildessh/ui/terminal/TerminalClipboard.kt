package io.github.tildessh.ui.terminal

import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

/** Clips go through Binder, which allows 1 MB for everything in transit. */
private const val MAX_COPY_BYTES = 500_000

internal class TerminalClipboard(private val platform: Clipboard) {
    suspend fun text(): String? =
        platform.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    /** False if [text] is too long, which would otherwise crash the app. */
    suspend fun copy(text: String): Boolean {
        if (!fitsClipboard(text)) return false
        platform.setClipEntry(ClipEntry(ClipData.newPlainText("", text)))
        return true
    }
}

internal fun fitsClipboard(text: String) = text.encodeToByteArray().size <= MAX_COPY_BYTES
