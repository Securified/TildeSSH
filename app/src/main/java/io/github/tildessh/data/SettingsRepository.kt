package io.github.tildessh.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.tildessh.data.storage.keepDamagedCopy
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import java.io.File
import java.io.IOException

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class HostSort { LAST_USED, NAME }

data class Settings(
    val appLock: Boolean = false,
    val lockAfterMinutes: Int = LOCK_AFTER_OPTIONS.first(),
    val blockScreenshots: Boolean = true,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val pureBlack: Boolean = false,
    val fontSizeSp: Int = 13,
    val idleDisconnectHours: Int = 0,
    val collapsedGroups: Set<String> = emptySet(),
    /** Separate, so a group named "Ungrouped" can't collide with it. */
    val ungroupedCollapsed: Boolean = false,
    val hostSort: HostSort = HostSort.LAST_USED,
) {
    companion object {
        val LOCK_AFTER_OPTIONS = listOf(5, 15, 60)
        val IDLE_OPTIONS = listOf(0, 1, 4, 12)
        val FONT_SIZES = 8..28
    }
}

/**
 * If the file can't be read, App lock counts as on whenever [canLock] says the phone has a screen lock, so
 * the app never opens unlocked by mistake. Reading is retried until it works.
 */
class SettingsRepository(private val store: DataStore<Preferences>, private val canLock: () -> Boolean) {

    private val _writeFailed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val writeFailed: SharedFlow<Unit> = _writeFailed.asSharedFlow()

    val settings: Flow<Settings> = store.data
        .map { p ->
            Settings(
                appLock = p[APP_LOCK] ?: DEFAULTS.appLock,
                lockAfterMinutes = p[LOCK_AFTER]?.takeIf { it in Settings.LOCK_AFTER_OPTIONS }
                    ?: DEFAULTS.lockAfterMinutes,
                blockScreenshots = p[BLOCK_SCREENSHOTS] ?: DEFAULTS.blockScreenshots,
                theme = p[THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: DEFAULTS.theme,
                dynamicColor = p[DYNAMIC_COLOR] ?: DEFAULTS.dynamicColor,
                pureBlack = p[PURE_BLACK] ?: DEFAULTS.pureBlack,
                fontSizeSp = (p[FONT_SIZE] ?: DEFAULTS.fontSizeSp).coerceIn(Settings.FONT_SIZES),
                idleDisconnectHours = p[IDLE_HOURS]?.takeIf { it in Settings.IDLE_OPTIONS } ?: DEFAULTS.idleDisconnectHours,
                collapsedGroups = p[COLLAPSED_GROUPS] ?: DEFAULTS.collapsedGroups,
                ungroupedCollapsed = p[UNGROUPED_COLLAPSED] ?: DEFAULTS.ungroupedCollapsed,
                hostSort = p[HOST_SORT]?.let { runCatching { HostSort.valueOf(it) }.getOrNull() } ?: DEFAULTS.hostSort,
            )
        }
        .retryWhen { e, attempt ->
            if (e !is IOException) return@retryWhen false
            // Only once: a wrong "no" from canLock on a later try would unlock the app.
            if (attempt == 0L) emit(DEFAULTS.copy(appLock = canLock()))
            delay(RETRY_MS)
            true
        }

    suspend fun setAppLock(on: Boolean) = edit { it[APP_LOCK] = on }
    suspend fun setLockAfter(minutes: Int) = edit { it[LOCK_AFTER] = minutes }
    suspend fun setBlockScreenshots(on: Boolean) = edit { it[BLOCK_SCREENSHOTS] = on }
    suspend fun setTheme(mode: ThemeMode) = edit { it[THEME] = mode.name }
    suspend fun setDynamicColor(on: Boolean) = edit { it[DYNAMIC_COLOR] = on }
    suspend fun setPureBlack(on: Boolean) = edit { it[PURE_BLACK] = on }
    suspend fun setFontSize(sp: Int) = edit { it[FONT_SIZE] = sp.coerceIn(Settings.FONT_SIZES) }
    suspend fun setIdleDisconnect(hours: Int) = edit { it[IDLE_HOURS] = hours }

    suspend fun setGroupCollapsed(group: String, collapsed: Boolean) = edit {
        val current = it[COLLAPSED_GROUPS] ?: emptySet()
        it[COLLAPSED_GROUPS] = if (collapsed) current + group else current - group
    }

    suspend fun setUngroupedCollapsed(collapsed: Boolean) = edit { it[UNGROUPED_COLLAPSED] = collapsed }
    suspend fun setHostSort(sort: HostSort) = edit { it[HOST_SORT] = sort.name }
    suspend fun resetToDefaults() = edit { it.clear() }

    /** Reported and not thrown, which would crash the app and end every session. */
    private suspend fun edit(change: (MutablePreferences) -> Unit) {
        try {
            store.edit { change(it) }
        } catch (_: IOException) {
            _writeFailed.tryEmit(Unit)
        }
    }

    companion object {
        /** Replaces a damaged file, because DataStore would refuse every change to it. */
        fun openStore(file: File, canLock: () -> Boolean): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { replacementFor(file, canLock()) },
            produceFile = { file },
        )

        /** The defaults, but with App lock on if the phone [canLock]. */
        internal fun replacementFor(file: File, canLock: Boolean): Preferences {
            file.keepDamagedCopy(file.readBytes())
            return preferencesOf(APP_LOCK to canLock)
        }

        private val DEFAULTS = Settings()
        private const val RETRY_MS = 2_000L

        private val APP_LOCK = booleanPreferencesKey("app_lock")
        private val LOCK_AFTER = intPreferencesKey("lock_after_minutes")
        private val BLOCK_SCREENSHOTS = booleanPreferencesKey("block_screenshots")
        private val THEME = stringPreferencesKey("theme")
        private val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val PURE_BLACK = booleanPreferencesKey("pure_black")
        private val FONT_SIZE = intPreferencesKey("font_size_sp")
        private val IDLE_HOURS = intPreferencesKey("idle_disconnect_hours")
        private val COLLAPSED_GROUPS = stringSetPreferencesKey("collapsed_groups")
        private val UNGROUPED_COLLAPSED = booleanPreferencesKey("ungrouped_collapsed")
        private val HOST_SORT = stringPreferencesKey("host_sort")
    }
}
