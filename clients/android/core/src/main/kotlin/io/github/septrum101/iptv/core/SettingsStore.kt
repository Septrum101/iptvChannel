package io.github.septrum101.iptv.core

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "iptv_settings")

private val KEY_SERVER = stringPreferencesKey("server_url")
private val KEY_TOKEN = stringPreferencesKey("token")

data class Settings(val serverUrl: String, val token: String) {
    val configured: Boolean get() = serverUrl.isNotBlank() && token.isNotBlank()
}

class SettingsStore(private val context: Context) {

    val flow: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(p[KEY_SERVER] ?: "", p[KEY_TOKEN] ?: "")
    }

    suspend fun current(): Settings = flow.first()

    suspend fun save(serverUrl: String, token: String) {
        context.dataStore.edit { p ->
            p[KEY_SERVER] = serverUrl.trim().trimEnd('/')
            p[KEY_TOKEN] = token.trim()
        }
    }

    suspend fun clear() {
        context.dataStore.edit { it.clear() }
    }
}
