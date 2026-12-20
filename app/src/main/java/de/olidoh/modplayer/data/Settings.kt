package de.olidoh.modplayer.data

import android.content.Context
import de.olidoh.modplayer.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class MusicFolder(val id: String, val name: String)

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _clientId = MutableStateFlow(
        BuildConfig.MS_CLIENT_ID.ifBlank { prefs.getString(KEY_CLIENT_ID, null).orEmpty() }
    )
    val clientId: StateFlow<String> = _clientId

    private val _folder = MutableStateFlow(readFolder())
    val folder: StateFlow<MusicFolder?> = _folder

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    private val _themeMode = MutableStateFlow(prefs.getInt(KEY_THEME, 0))
    /** 0 = wie das Handy, 1 = hell, 2 = dunkel */
    val themeMode: StateFlow<Int> = _themeMode

    private val _librarySort = MutableStateFlow(prefs.getInt("library_sort", 0))
    /** Sortierung der Bibliothek, siehe [de.olidoh.modplayer.ui.TrackSort] */
    val librarySort: StateFlow<Int> = _librarySort
    fun setLibrarySort(v: Int) { prefs.edit().putInt("library_sort", v).apply(); _librarySort.value = v }

    private val _playlistSort = MutableStateFlow(prefs.getInt("playlist_sort", 0))
    /** Sortierung innerhalb von Playlists, siehe [de.olidoh.modplayer.ui.TrackSort] */
    val playlistSort: StateFlow<Int> = _playlistSort
    fun setPlaylistSort(v: Int) { prefs.edit().putInt("playlist_sort", v).apply(); _playlistSort.value = v }

    private val _volume = MutableStateFlow(prefs.getInt(KEY_VOLUME, 100))
    /** App-Lautstärke in Prozent (0–100), zusätzlich zur Lautstärke des Handys */
    val volume: StateFlow<Int> = _volume

    /** Zufallswiedergabe und Wiederholen bleiben eingestellt, auch nach Neustart der App oder neuer Playlist */
    var shuffle: Boolean
        get() = prefs.getBoolean("shuffle", false)
        set(value) = prefs.edit().putBoolean("shuffle", value).apply()

    /** Player.REPEAT_MODE_* */
    var repeatMode: Int
        get() = prefs.getInt("repeat_mode", 0)
        set(value) = prefs.edit().putInt("repeat_mode", value).apply()

    private val _syncEnabled = MutableStateFlow(prefs.getBoolean(KEY_SYNC, true))
    val syncEnabled: StateFlow<Boolean> = _syncEnabled

    fun setThemeMode(mode: Int) {
        prefs.edit().putInt(KEY_THEME, mode).apply()
        _themeMode.value = mode
    }

    fun setVolume(percent: Int) {
        val v = percent.coerceIn(0, 100)
        prefs.edit().putInt(KEY_VOLUME, v).apply()
        _volume.value = v
    }

    fun setSyncEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_SYNC, value).apply()
        _syncEnabled.value = value
    }

    var lastSync: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNC, value).apply()

    /** Bereits importierte M3U-Dateien von OneDrive (ID → Änderungszeit), damit nichts doppelt importiert wird. */
    fun importedM3u(): Set<String> = prefs.getStringSet(KEY_M3U, emptySet()).orEmpty()
    fun clearImportedM3u() {
        prefs.edit().remove(KEY_M3U).apply()
    }

    fun markM3uImported(key: String) {
        prefs.edit().putStringSet(KEY_M3U, importedM3u() + key).apply()
    }

    fun setClientId(id: String) {
        prefs.edit().putString(KEY_CLIENT_ID, id.trim()).apply()
        _clientId.value = BuildConfig.MS_CLIENT_ID.ifBlank { id.trim() }
    }

    fun setFolder(folder: MusicFolder?) {
        prefs.edit().apply {
            if (folder == null) remove(KEY_FOLDER_ID).remove(KEY_FOLDER_NAME)
            else putString(KEY_FOLDER_ID, folder.id).putString(KEY_FOLDER_NAME, folder.name)
        }.apply()
        _folder.value = folder
    }

    fun setWifiOnly(value: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()
        _wifiOnly.value = value
    }

    private fun readFolder(): MusicFolder? {
        val id = prefs.getString(KEY_FOLDER_ID, null) ?: return null
        return MusicFolder(id, prefs.getString(KEY_FOLDER_NAME, null) ?: "OneDrive")
    }

    private companion object {
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_FOLDER_ID = "folder_id"
        const val KEY_FOLDER_NAME = "folder_name"
        const val KEY_WIFI_ONLY = "wifi_only"
        const val KEY_THEME = "theme_mode"
        const val KEY_VOLUME = "volume"
        const val KEY_SYNC = "sync_enabled"
        const val KEY_LAST_SYNC = "last_sync"
        const val KEY_M3U = "imported_m3u"
    }
}
