package io.github.tildessh.ui.home

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tildessh.data.HostRepository
import io.github.tildessh.data.HostSort
import io.github.tildessh.data.LoadError
import io.github.tildessh.data.Settings
import io.github.tildessh.data.SettingsRepository
import io.github.tildessh.data.model.Host
import io.github.tildessh.session.SessionInfo
import io.github.tildessh.session.SessionManager
import io.github.tildessh.session.SessionStatus
import io.github.tildessh.ui.UndoableDelete
import io.github.tildessh.ui.WhileUiSubscribed
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * [status] is null without tabs. Otherwise it is the most relevant one: connected, connecting, failed,
 * disconnected. [connected] counts live connections, [open] also those still connecting, and [tabs]
 * every tab.
 */
data class HostRow(
    val host: Host,
    val status: SessionStatus? = null,
    val connected: Int = 0,
    val open: Int = 0,
    val tabs: Int = 0,
)

/** [name] is null for the ungrouped hosts. */
data class HostSection(val name: String?, val rows: List<HostRow>, val collapsed: Boolean) {
    val connected: Int get() = rows.sumOf { it.connected }

    /** Shown while collapsed. Failures are left to the host rows. */
    val status: SessionStatus?
        get() = when {
            connected > 0 -> SessionStatus.CONNECTED
            rows.any { it.status == SessionStatus.CONNECTING } -> SessionStatus.CONNECTING
            else -> null
        }
}

/** [query] is the search the [sections] were filtered with. Until [loaded], no hosts doesn't mean there are none. */
data class HomeState(
    val loaded: Boolean = false,
    val sections: List<HostSection> = emptyList(),
    val hasHosts: Boolean = false,
    val loadError: LoadError? = null,
    val sort: HostSort = HostSort.LAST_USED,
    val query: String = "",
)

/** So "web2" comes before "web10". ICU's numeric collation isn't available in JVM unit tests. */
internal val NaturalOrder = Comparator<String> { a, b ->
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isLatinDigit() && b[j].isLatinDigit()) {
            val endA = a.digitsEnd(i)
            val endB = b.digitsEnd(j)
            // Compared as strings, so long numbers can't overflow.
            val numA = a.substring(i, endA).trimStart('0')
            val numB = b.substring(j, endB).trimStart('0')
            val byValue = if (numA.length != numB.length) numA.length - numB.length else numA.compareTo(numB)
            if (byValue != 0) return@Comparator byValue
            i = endA
            j = endB
        } else {
            val byChar = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (byChar != 0) return@Comparator byChar
            i++
            j++
        }
    }
    (a.length - i) - (b.length - j)
}

private fun Char.isLatinDigit() = this in '0'..'9'

private fun String.digitsEnd(start: Int): Int {
    var end = start
    while (end < length && this[end].isLatinDigit()) end++
    return end
}

/** Never-used hosts have [Host.lastUsed] 0, so they come last, by name. */
internal fun hostOrder(sort: HostSort): Comparator<Host> {
    val byName = compareBy(NaturalOrder) { host: Host -> host.label }
    return when (sort) {
        HostSort.NAME -> byName
        HostSort.LAST_USED -> compareByDescending<Host> { it.lastUsed }.then(byName)
    }
}

internal val SectionOrder: Comparator<String?> = nullsLast(NaturalOrder)

/** [tabs] is how many session tabs it had. */
class DeletedHost(val host: Host, val tabs: Int)

class HomeViewModel(
    private val hosts: HostRepository,
    private val sessions: SessionManager,
    private val settings: SettingsRepository,
    currentSettings: StateFlow<Settings?>,
) : ViewModel() {
    val query = TextFieldState()

    val state: StateFlow<HomeState> = combine(
        hosts.items,
        sessions.infos,
        snapshotFlow { query.text.toString() },
        currentSettings.filterNotNull(),
        hosts.loadError,
    ) { hosts, sessions, q, settings, loadError ->
        val byHost = sessions.groupBy { it.host.id }
        val filtered = hosts.filter {
            q.isBlank() || it.label.contains(q, true) || it.address.contains(q, true) ||
                it.groupName?.contains(q, true) == true
        }
        val grouped = filtered.groupBy { it.groupName }
        val ungroupedHeader = grouped.size > 1
        val order = hostOrder(settings.hostSort)
        val sections = grouped
            .map { (name, list) ->
                val collapsed = if (name == null) ungroupedHeader && settings.ungroupedCollapsed else name in settings.collapsedGroups
                HostSection(
                    name = name,
                    rows = list.sortedWith(order).map { hostRow(it, byHost[it.id].orEmpty()) },
                    collapsed = q.isBlank() && collapsed,
                )
            }
            .sortedWith(compareBy<HostSection, String?>(SectionOrder) { it.name })
        HomeState(loaded = true, sections, hosts.isNotEmpty(), loadError, settings.hostSort, q)
    }.onStart { hosts.loaded.first { it } }.stateIn(viewModelScope, WhileUiSubscribed, HomeState())

    fun toggleGroup(name: String?, collapsed: Boolean) {
        viewModelScope.launch {
            if (name == null) settings.setUngroupedCollapsed(collapsed) else settings.setGroupCollapsed(name, collapsed)
        }
    }

    fun setSort(sort: HostSort) {
        viewModelScope.launch { settings.setHostSort(sort) }
    }

    /** Tabs are closed by host, since a connection that is still starting gets its tab later. */
    val deletion = UndoableDelete<DeletedHost>(
        restore = { viewModelScope.launch { hosts.upsert(it.host) } },
        onFinal = { sessions.closeHost(it.host.id) },
    )

    /** If the delete can't be saved, the host and its tabs stay. */
    fun delete(host: Host) {
        viewModelScope.launch {
            if (!hosts.delete(host.id)) return@launch
            deletion.offer(DeletedHost(host, tabs = sessions.infos.value.count { it.host.id == host.id }))
        }
    }

    fun closeSessions(host: Host) = sessions.closeHost(host.id)

    override fun onCleared() = deletion.finish()

    private fun hostRow(host: Host, sessions: List<SessionInfo>): HostRow {
        val statuses = sessions.map { it.status }
        val status = listOf(
            SessionStatus.CONNECTED,
            SessionStatus.CONNECTING,
            SessionStatus.FAILED,
            SessionStatus.DISCONNECTED,
        ).firstOrNull { it in statuses }
        return HostRow(
            host,
            status,
            connected = statuses.count { it == SessionStatus.CONNECTED },
            open = sessions.count { it.isActive },
            tabs = sessions.size,
        )
    }
}
