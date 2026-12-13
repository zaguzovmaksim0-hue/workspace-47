package dev.junta.firmamobile.ui.shell

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.appearanceDataStore by preferencesDataStore(
    name = "appearance",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
private val themeKey = stringPreferencesKey("theme")
private val motionKey = booleanPreferencesKey("reduce_motion")

internal enum class AppTheme {
    System,
    Light,
    Dark;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }
}

internal data class AppAppearance(val theme: AppTheme = AppTheme.System, val reduceMotion: Boolean = false)

/** Only two independent preferences. Never persist session details, language or certificate data here. */
internal class AppAppearancePreferences(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.appearanceDataStore)

    val values: Flow<AppAppearance> = store.data.map { record ->
        val theme = AppTheme.entries.firstOrNull { it.name == record[themeKey] } ?: AppTheme.System
        AppAppearance(theme, record[motionKey] == true)
    }.catch { error ->
        if (error !is IOException) throw error
        emit(AppAppearance(reduceMotion = true))
    }.distinctUntilChanged()

    suspend fun setTheme(theme: AppTheme) {
        store.edit { it[themeKey] = theme.name }
    }

    suspend fun setReduceMotion(reduce: Boolean) {
        store.edit { it[motionKey] = reduce }
    }
}
