package com.riyadm.codeclyra.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.riyadm.codeclyra.media.EncoderPref
import com.riyadm.codeclyra.media.JobSpec
import com.riyadm.codeclyra.media.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonArray
import java.io.IOException

/** A damaged file is replaced with the defaults; otherwise the app could never start again. */
val Context.settingsStore by preferencesDataStore("settings", ReplaceFileCorruptionHandler { emptyPreferences() })

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class SaveTo { DEFAULT, NEXT_TO_ORIGINAL, FOLDER }
enum class LibrarySort { DATE, NAME, SIZE, DURATION }

data class AppSettings(
    val loaded: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val saveTo: SaveTo = SaveTo.DEFAULT,
    val folderUri: String = "",
    val encoder: EncoderPref = EncoderPref.AUTO,
    /** "{name}" plus the tool's own suffix; may contain {name} {tool} {date} {time} {res} {codec}. */
    val namePattern: String = "{name}_{tool}",
    val keepMetadata: Boolean = true,
    val removeLocation: Boolean = false,
    val keepDates: Boolean = true,
    val keepScreenOn: Boolean = false,
    val resultSound: Boolean = true,
    val sort: LibrarySort = LibrarySort.DATE,
    val sortAscending: Boolean = false,
    val grid: Boolean = true,
    val profiles: List<Profile> = emptyList(),
    val defaultProfile: String = "",
    /** Last used options per tool, so the next visit starts where the last one ended. */
    val lastSpecs: Map<String, String> = emptyMap(),
    val rememberLast: Boolean = true,
    val backgroundTipSeen: Boolean = false,
    /** Ask GitHub once a day whether there is a new version. */
    val autoUpdate: Boolean = true,
    val lastUpdateCheck: Long = 0,
    /** The description of a newer version, kept so that it is offered again at the next start. */
    val foundUpdate: String = "",
    /** The version whose offer was put off; the next one is offered again. */
    val skippedUpdate: Int = 0,
    /** Set right before Android replaces the app, so that the new version can say that it worked. */
    val updatingTo: Int = 0,
)

class Settings(private val store: DataStore<Preferences>, private val scope: CoroutineScope) {
    private object K {
        val theme = stringPreferencesKey("theme"); val dynamic = booleanPreferencesKey("dynamic"); val saveTo = stringPreferencesKey("saveTo")
        val folder = stringPreferencesKey("folder"); val encoder = stringPreferencesKey("encoder"); val pattern = stringPreferencesKey("pattern")
        val meta = booleanPreferencesKey("meta"); val noLoc = booleanPreferencesKey("noLoc"); val dates = booleanPreferencesKey("dates")
        val screen = booleanPreferencesKey("screen"); val sound = booleanPreferencesKey("sound"); val sort = stringPreferencesKey("sort")
        val asc = booleanPreferencesKey("asc"); val grid = booleanPreferencesKey("grid"); val profiles = stringPreferencesKey("profiles")
        val defProfile = stringPreferencesKey("defProfile"); val remember = booleanPreferencesKey("remember"); val tip = booleanPreferencesKey("tip")
        val version = intPreferencesKey("version")
        val autoUpdate = booleanPreferencesKey("autoUpdate"); val lastCheck = longPreferencesKey("lastUpdateCheck"); val found = stringPreferencesKey("foundUpdate"); val skipped = intPreferencesKey("skippedUpdate"); val updating = intPreferencesKey("updatingTo")
    }

    val state: StateFlow<AppSettings> = store.data.catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::read).stateIn(scope, SharingStarted.Eagerly, AppSettings())

    private fun read(p: Preferences): AppSettings {
        val d = AppSettings()
        return AppSettings(
            loaded = true,
            theme = p[K.theme]?.let { v -> ThemeMode.entries.firstOrNull { it.name == v } } ?: d.theme,
            dynamicColor = p[K.dynamic] ?: d.dynamicColor,
            saveTo = p[K.saveTo]?.let { v -> SaveTo.entries.firstOrNull { it.name == v } } ?: d.saveTo,
            folderUri = p[K.folder] ?: "",
            encoder = p[K.encoder]?.let { v -> EncoderPref.entries.firstOrNull { it.name == v } } ?: d.encoder,
            namePattern = p[K.pattern] ?: d.namePattern,
            keepMetadata = p[K.meta] ?: d.keepMetadata,
            removeLocation = p[K.noLoc] ?: d.removeLocation,
            keepDates = p[K.dates] ?: d.keepDates,
            keepScreenOn = p[K.screen] ?: d.keepScreenOn,
            resultSound = p[K.sound] ?: d.resultSound,
            sort = p[K.sort]?.let { v -> LibrarySort.entries.firstOrNull { it.name == v } } ?: d.sort,
            sortAscending = p[K.asc] ?: d.sortAscending,
            grid = p[K.grid] ?: d.grid,
            profiles = p[K.profiles]?.let(::readProfiles) ?: emptyList(),
            defaultProfile = p[K.defProfile] ?: "",
            lastSpecs = p.asMap().entries.filter { it.key.name.startsWith("last_") }.associate { it.key.name.removePrefix("last_") to it.value.toString() },
            rememberLast = p[K.remember] ?: d.rememberLast,
            backgroundTipSeen = p[K.tip] ?: d.backgroundTipSeen,
            autoUpdate = p[K.autoUpdate] ?: d.autoUpdate, lastUpdateCheck = p[K.lastCheck] ?: 0, foundUpdate = p[K.found] ?: "", skippedUpdate = p[K.skipped] ?: 0, updatingTo = p[K.updating] ?: 0,
        )
    }

    /** One by one, so a profile this version cannot read does not hide the others. */
    private fun readProfiles(text: String): List<Profile> = runCatching { AppJson.parseToJsonElement(text).jsonArray.mapNotNull { e -> runCatching { AppJson.decodeFromJsonElement(Profile.serializer(), e) }.getOrNull() } }.getOrDefault(emptyList())

    /** [f] gets what is stored at that moment, so two changes in a row cannot undo each other. */
    fun update(f: (AppSettings) -> AppSettings) = edit { write(it, f) }

    /** Like [update], but returns only when it is stored. */
    suspend fun updateNow(f: (AppSettings) -> AppSettings) { try { store.edit { write(it, f) } } catch (_: IOException) { } }

    private fun write(p: MutablePreferences, f: (AppSettings) -> AppSettings) {
        val old = read(p)
        val n = f(old)
        p[K.theme] = n.theme.name; p[K.dynamic] = n.dynamicColor; p[K.saveTo] = n.saveTo.name; p[K.folder] = n.folderUri
        p[K.encoder] = n.encoder.name; p[K.pattern] = n.namePattern; p[K.meta] = n.keepMetadata; p[K.noLoc] = n.removeLocation
        p[K.dates] = n.keepDates; p[K.screen] = n.keepScreenOn; p[K.sound] = n.resultSound; p[K.sort] = n.sort.name
        p[K.asc] = n.sortAscending; p[K.grid] = n.grid; p[K.defProfile] = n.defaultProfile; p[K.remember] = n.rememberLast; p[K.tip] = n.backgroundTipSeen
        p[K.autoUpdate] = n.autoUpdate; p[K.lastCheck] = n.lastUpdateCheck; p[K.found] = n.foundUpdate; p[K.skipped] = n.skippedUpdate; p[K.updating] = n.updatingTo
        if (n.profiles != old.profiles) p[K.profiles] = AppJson.encodeToString(n.profiles)
    }

    /** A full disk must cost a changed preference, not the app. */
    private fun edit(f: (MutablePreferences) -> Unit) {
        scope.launch { try { store.edit { f(it) } } catch (_: IOException) { } }
    }

    /** Remembers the options of a tool without the things that belong to one particular file. */
    fun rememberSpec(spec: JobSpec) {
        if (!state.value.rememberLast) return
        val clean = spec.copy(
            inputs = emptyList(), trim = spec.trim.copy(segments = emptyList()), outputName = "", tracks = com.riyadm.codeclyra.media.TrackOpts(),
            meta = spec.meta.copy(edits = emptyMap(), coverUri = null), video = spec.video.copy(crop = null, burnSubtitle = -1, watermark = null),
        )
        edit { it[stringPreferencesKey("last_${spec.tool.name}")] = AppJson.encodeToString(JobSpec.serializer(), clean) }
    }

    fun lastSpec(tool: com.riyadm.codeclyra.media.Tool): JobSpec? = state.value.lastSpecs[tool.name]?.takeIf { state.value.rememberLast }
        ?.let { runCatching { AppJson.decodeFromString(JobSpec.serializer(), it) }.getOrNull() }
}
