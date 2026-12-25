package io.github.tildessh

import android.content.Context
import android.content.Intent
import io.github.tildessh.ui.MainActivity

/** Navigation intents shared outside the UI layer. */
object AppIntents {
    const val EXTRA_SHOW_TERMINAL = "io.github.tildessh.extra.SHOW_TERMINAL"

    fun showTerminal(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_SHOW_TERMINAL, true)
}
