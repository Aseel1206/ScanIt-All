package com.scanitall.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")

enum class Toggle(val default: Boolean) {
    VIBRATE(true), BEEP(false), AUTO_COPY(false), AUTO_ZOOM(true), SAVE_HISTORY(true), DYNAMIC_COLOR(false), HINDI(false),
}

data class Settings(val theme: String = "system", val toggles: Map<Toggle, Boolean> = emptyMap()) {
    operator fun get(t: Toggle) = toggles[t] ?: t.default
}

class SettingsRepo(private val context: Context) {
    private val themeKey = stringPreferencesKey("theme")
    private fun key(t: Toggle) = booleanPreferencesKey(t.name.lowercase())

    val flow = context.store.data.map { p ->
        Settings(p[themeKey] ?: "system", Toggle.entries.associateWith { p[key(it)] ?: it.default })
    }

    suspend fun set(t: Toggle, value: Boolean) { context.store.edit { it[key(t)] = value } }
    suspend fun setTheme(value: String) { context.store.edit { it[themeKey] = value } }
}
