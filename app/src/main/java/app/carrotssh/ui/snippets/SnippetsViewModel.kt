package app.carrotssh.ui.snippets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.carrotssh.AppContainer
import app.carrotssh.data.LoadError
import app.carrotssh.data.model.Snippet
import app.carrotssh.ui.UndoableDelete
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class SnippetsViewModel(private val c: AppContainer) : ViewModel() {
    val snippets: StateFlow<List<Snippet>> = c.snippets.items
    val loadError: StateFlow<LoadError?> = c.snippets.loadError

    val deletion = UndoableDelete<IndexedValue<Snippet>>(
        restore = { viewModelScope.launch { c.snippets.restore(it.value, it.index) } },
    )

    fun save(snippet: Snippet) {
        viewModelScope.launch { c.snippets.upsert(snippet) }
    }

    fun delete(snippet: Snippet) {
        val index = snippets.value.indexOfFirst { it.id == snippet.id }
        if (index < 0) return
        viewModelScope.launch { if (c.snippets.delete(snippet.id)) deletion.offer(IndexedValue(index, snippet)) }
    }
}
