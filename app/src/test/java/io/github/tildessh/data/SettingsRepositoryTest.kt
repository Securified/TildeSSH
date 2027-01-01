package io.github.tildessh.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeStore(override val data: Flow<Preferences>) : DataStore<Preferences> {
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw IOException("disk full")
    }

    private class MemoryStore : DataStore<Preferences> {
        private val state = kotlinx.coroutines.flow.MutableStateFlow<Preferences>(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private val unreadable = FakeStore(flow { throw IOException("unreadable") })

    @Test fun unreadableSettingsKeepAppLockOn() = runTest {
        assertTrue(SettingsRepository(unreadable, canLock = { true }).settings.first().appLock)
    }

    @Test fun unreadableSettingsWithoutScreenLockLeaveAppLockOff() = runTest {
        assertFalse(SettingsRepository(unreadable, canLock = { false }).settings.first().appLock)
    }

    @Test fun settingsAreReadAgainAfterAFailure() = runTest {
        var reads = 0
        val store = FakeStore(flow { if (++reads <= 2) throw IOException("busy") else emit(preferencesOf(intPreferencesKey("font_size_sp") to 20)) })
        val answers = ArrayDeque(listOf(true, false))
        val seen = SettingsRepository(store, canLock = answers::removeFirst).settings.take(2).toList()
        assertEquals(listOf(true, false), seen.map { it.appLock })
        assertEquals(20, seen.last().fontSizeSp)
    }

    @Test fun readableSettingsUseTheStoredValue() = runTest {
        val repository = SettingsRepository(FakeStore(flowOf(emptyPreferences())), canLock = { true })
        assertFalse(repository.settings.first().appLock)
    }

    @Test fun storedFontSizeIsKeptInRange() = runTest {
        for ((stored, shown) in listOf(1 to 8, 8 to 8, 13 to 13, 28 to 28, 99 to 28)) {
            val store = FakeStore(flowOf(preferencesOf(intPreferencesKey("font_size_sp") to stored)))
            assertEquals(shown, SettingsRepository(store, canLock = { true }).settings.first().fontSizeSp)
        }
    }

    @Test fun failedSaveIsReportedInsteadOfThrown() = runTest {
        val repository = SettingsRepository(FakeStore(flowOf(emptyPreferences())), canLock = { true })
        var reported = false
        backgroundScope.launch { repository.writeFailed.collect { reported = true } }
        runCurrent()
        repository.setFontSize(20)
        runCurrent()
        assertTrue(reported)
    }

    @Test fun resetToDefaultsClearsStoredValues() = runTest {
        val repository = SettingsRepository(MemoryStore(), canLock = { true })
        repository.setAppLock(true)
        repository.setTheme(ThemeMode.DARK)
        repository.setFontSize(20)
        repository.resetToDefaults()
        assertEquals(Settings(), repository.settings.first())
    }

    @Test fun damagedFileIsKeptAndReplacedWithAppLockOn() = runTest {
        val file = File(tmp.root, "settings.preferences_pb").apply { writeText("damaged") }
        val replacement = SettingsRepository.replacementFor(file, canLock = true)
        val repository = SettingsRepository(FakeStore(flowOf(replacement)), canLock = { false })
        assertEquals(Settings(appLock = true), repository.settings.first())
        assertEquals("damaged", tmp.root.listFiles { f -> ".corrupt-" in f.name }!!.single().readText())
    }

    /** App lock is also on when the store fails, as it does on Windows. Only the copy shows the file was replaced. */
    @Test fun openingADamagedFileReplacesIt() = runTest {
        val file = File(tmp.root, "settings.preferences_pb").apply { writeText("damaged") }
        val store = SettingsRepository.openStore(file, canLock = { true })
        assertTrue(SettingsRepository(store, canLock = { true }).settings.first().appLock)
        assertEquals("damaged", tmp.root.listFiles { f -> ".corrupt-" in f.name }!!.single().readText())
    }
}
