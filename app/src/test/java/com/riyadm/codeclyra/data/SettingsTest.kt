package com.riyadm.codeclyra.data

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.riyadm.codeclyra.media.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file get() = File(folder.root, "s.preferences_pb")
    private fun data() = PreferenceDataStoreFactory.create(ReplaceFileCorruptionHandler { emptyPreferences() }, scope = scope) { file }
    private fun Settings.wait(f: (AppSettings) -> Boolean) = runBlocking { withTimeout(5000) { state.first { it.loaded && f(it) } } }

    @After fun stop() = scope.cancel()

    @Test
    fun quickChangesDoNotUndoEachOther() {
        val s = Settings(data(), scope)
        s.wait { true }
        s.update { it.copy(saveTo = SaveTo.FOLDER, folderUri = "content://card") }
        s.update { it.copy(backgroundTipSeen = true) }
        s.update { it.copy(grid = false) }
        val n = s.wait { !it.grid }
        assertEquals("the folder is still set", SaveTo.FOLDER to "content://card", n.saveTo to n.folderUri)
        assertEquals(true, n.backgroundTipSeen)
    }

    @Test
    fun aChangeBeforeLoadingKeepsTheRest() {
        val d = data()
        runBlocking { d.edit { it[stringPreferencesKey("folder")] = "content://card"; it[stringPreferencesKey("saveTo")] = "FOLDER" } }
        val s = Settings(d, scope)
        s.update { it.copy(theme = ThemeMode.DARK) }
        assertEquals("content://card", s.wait { it.theme == ThemeMode.DARK }.folderUri)
    }

    @Test
    fun oneUnreadableProfileDoesNotHideTheOthers() {
        val d = data()
        val good = Profile("1", "Mine", Container.MP4, VideoOpts(), AudioOpts())
        runBlocking { d.edit { it[stringPreferencesKey("profiles")] = "[${AppJson.encodeToString(Profile.serializer(), good)},{\"id\":\"2\",\"name\":\"x\",\"container\":\"HOLOGRAM\"}]"; it[stringPreferencesKey("theme")] = "NEON" } }
        val s = Settings(d, scope).wait { true }
        assertEquals(listOf(good), s.profiles)
        assertEquals("unknown values fall back", ThemeMode.SYSTEM, s.theme)
    }

    @Test
    fun aDamagedFileGivesDefaults() {
        file.writeText("this is not a settings file")
        val s = Settings(data(), scope)
        assertEquals(AppSettings(loaded = true), s.wait { true })
        s.update { it.copy(grid = false) }
        s.wait { !it.grid }
    }

    @Test
    fun rememberedOptionsLeaveTheFileBehind() {
        val s = Settings(data(), scope)
        s.wait { true }
        s.rememberSpec(JobSpec(Tool.CONVERT, listOf(InputRef("u", "secret.mp4")), Container.MKV, VideoOpts(quality = 80, crop = CropRect(0f, 0f, 0.5f, 1f)), trim = TrimOpts(listOf(Segment(1, 2)))))
        s.wait { it.lastSpecs.isNotEmpty() }
        assertEquals(JobSpec(Tool.CONVERT, emptyList(), Container.MKV, VideoOpts(quality = 80)), s.lastSpec(Tool.CONVERT))
        assertEquals(null, s.lastSpec(Tool.GIF))
    }
}
