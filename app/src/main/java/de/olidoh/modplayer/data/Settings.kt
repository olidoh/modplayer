package de.olidoh.modplayer.data

import android.content.Context
import de.olidoh.modplayer.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class MusicFolder(val id: String, val name: String)

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _clientId = MutableStateFlow(
        prefs.getString(KEY_CLIENT_ID, null)?.takeIf { it.isNotBlank() } ?: BuildConfig.MS_CLIENT_ID
    )
    val clientId: StateFlow<String> = _clientId

    private val _folder = MutableStateFlow(readFolder())
    val folder: StateFlow<MusicFolder?> = _folder

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(KEY_WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    fun setClientId(id: String) {
        prefs.edit().putString(KEY_CLIENT_ID, id.trim()).apply()
        _clientId.value = id.trim().ifBlank { BuildConfig.MS_CLIENT_ID }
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
    }
}
