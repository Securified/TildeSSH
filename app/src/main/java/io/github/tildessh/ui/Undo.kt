package io.github.tildessh.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The last deletion, while it can still be undone. [onFinal] runs once it can't be any more. */
class UndoableDelete<T : Any>(private val restore: (T) -> Unit, private val onFinal: (T) -> Unit = {}) {
    private val _deleted = MutableStateFlow<T?>(null)
    val deleted: StateFlow<T?> = _deleted.asStateFlow()

    fun offer(item: T) {
        finish()
        _deleted.value = item
    }

    fun undo(item: T) {
        if (_deleted.compareAndSet(item, null)) restore(item)
    }

    fun finish(item: T? = deleted.value) {
        if (item != null && _deleted.compareAndSet(item, null)) onFinal(item)
    }
}

/** Undo has a snackbar host of its own. In a shared one, an error would wait for Undo to go. */
@Composable
fun <T : Any> UndoSnackbarHost(undo: UndoableDelete<T>, message: (T) -> String) {
    val host = remember { SnackbarHostState() }
    val deleted by undo.deleted.collectAsStateWithLifecycle()
    val undoLabel = stringResource(R.string.action_undo)
    LaunchedEffect(deleted) {
        val item = deleted ?: return@LaunchedEffect
        val result = host.showSnackbar(message(item), undoLabel, withDismissAction = true, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) undo.undo(item) else undo.finish(item)
    }
    // Leaving the screen ends Undo, but rotating it doesn't.
    val activity = LocalActivity.current
    DisposableEffect(undo) {
        onDispose { if (activity?.isChangingConfigurations != true) undo.finish() }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        SnackbarHost(host)
        SnackbarHost(LocalSnackbar.current)
    }
}
