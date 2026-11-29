package io.github.septrum101.iptv.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "iptv_settings")

private val KEY_SERVER = stringPreferencesKey("server_url")
private val KEY_TOKEN = stringPreferencesKey("token")
private val KEY_SHOW_CLOCK = booleanPreferencesKey("show_clock")
private val KEY_SHOW_BATTERY = booleanPreferencesKey("show_battery")
private val KEY_LAST_CHANNEL = stringPreferencesKey("last_channel")

data class Settings(
    val serverUrl: String,
    val token: String,
    val showClock: Boolean = true,
    val showBattery: Boolean = true,
) {
    val configured: Boolean get() = serverUrl.isNotBlank() && token.isNotBlank()
}

class SettingsStore(private val context: Context) {

    val flow: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            serverUrl = p[KEY_SERVER] ?: "",
            token = p[KEY_TOKEN] ?: "",
            showClock = p[KEY_SHOW_CLOCK] ?: true,
            showBattery = p[KEY_SHOW_BATTERY] ?: true,
        )
    }

    suspend fun current(): Settings = flow.first()

    suspend fun save(serverUrl: String, token: String) {
        context.dataStore.edit { p ->
            p[KEY_SERVER] = serverUrl.trim().trimEnd('/')
            p[KEY_TOKEN] = token.trim()
        }
    }

    suspend fun saveDisplay(showClock: Boolean, showBattery: Boolean) {
        context.dataStore.edit { p ->
            p[KEY_SHOW_CLOCK] = showClock
            p[KEY_SHOW_BATTERY] = showBattery
        }
    }

    /** Clears the connection settings only (server/token/last channel) and keeps the display
     *  preferences (clock/battery). keepServer=true also keeps the server address, so unpairing and
     *  re-pairing a TV does not mean retyping the URL on a D-pad. */
    suspend fun clearCredentials(keepServer: Boolean = false) {
        context.dataStore.edit { p ->
            if (!keepServer) p.remove(KEY_SERVER)
            p.remove(KEY_TOKEN)
            p.remove(KEY_LAST_CHANNEL)
        }
    }

    suspend fun lastChannel(): String? = context.dataStore.data.first()[KEY_LAST_CHANNEL]

    suspend fun saveLastChannel(uuid: String) {
        context.dataStore.edit { it[KEY_LAST_CHANNEL] = uuid }
    }

    suspend fun clear() {
        context.dataStore.edit { it.clear() }
    }
}
