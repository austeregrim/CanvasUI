package org.canvasui.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.canvasui.app.core.model.GenerationMetadata
import org.canvasui.app.core.model.ServerProfile

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "canvasui_settings")

enum class ThemePreference(val label: String) {
    DARK("Dark Studio"),
    LIGHT("Light"),
    SYSTEM("Follow System")
}

data class AppSettings(
    val servers: List<ServerProfile> = listOf(defaultServer()),
    val activeServerId: String? = null,
    val themePreference: ThemePreference = ThemePreference.DARK,
    val activeStyleId: String? = null,
    val defaultCanvasWidth: Int = 1024,
    val defaultCanvasHeight: Int = 1024,
    val keepScreenOn: Boolean = true,
    val autoSaveEnabled: Boolean = true,
    val lastActiveProjectId: String? = null,
    val promptHistory: List<GenerationMetadata> = emptyList()
) {
    val activeServer: ServerProfile?
        get() = servers.firstOrNull { it.id == activeServerId } ?: servers.firstOrNull()

    companion object {
        fun defaultServer(): ServerProfile = ServerProfile(
            id = "default-local",
            name = "Home ComfyUI",
            baseUrl = "http://192.168.1.100:8188"
        )
    }
}

class SettingsRepository(
    private val context: Context,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
) {
    private object Keys {
        val SERVERS_JSON = stringPreferencesKey("servers_json")
        val ACTIVE_SERVER_ID = stringPreferencesKey("active_server_id")
        val THEME_PREF = stringPreferencesKey("theme_preference")
        val ACTIVE_STYLE_ID = stringPreferencesKey("active_style_id")
        val DEFAULT_WIDTH = intPreferencesKey("default_canvas_width")
        val DEFAULT_HEIGHT = intPreferencesKey("default_canvas_height")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val AUTO_SAVE_ENABLED = booleanPreferencesKey("auto_save_enabled")
        val LAST_ACTIVE_PROJECT_ID = stringPreferencesKey("last_active_project_id")
        val PROMPT_HISTORY_JSON = stringPreferencesKey("prompt_history_json")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val serversRaw = prefs[Keys.SERVERS_JSON]
        val servers = if (serversRaw.isNullOrBlank()) {
            listOf(AppSettings.defaultServer())
        } else {
            runCatching { json.decodeFromString<List<ServerProfile>>(serversRaw) }
                .getOrElse { listOf(AppSettings.defaultServer()) }
        }
        val theme = prefs[Keys.THEME_PREF]?.let { raw ->
            runCatching { ThemePreference.valueOf(raw) }.getOrNull()
        } ?: ThemePreference.DARK

        val historyRaw = prefs[Keys.PROMPT_HISTORY_JSON]
        val promptHistory = if (historyRaw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<GenerationMetadata>>(historyRaw) }
                .getOrDefault(emptyList())
        }

        AppSettings(
            servers = servers.ifEmpty { listOf(AppSettings.defaultServer()) },
            activeServerId = prefs[Keys.ACTIVE_SERVER_ID] ?: servers.firstOrNull()?.id,
            themePreference = theme,
            activeStyleId = prefs[Keys.ACTIVE_STYLE_ID],
            defaultCanvasWidth = prefs[Keys.DEFAULT_WIDTH] ?: 1024,
            defaultCanvasHeight = prefs[Keys.DEFAULT_HEIGHT] ?: 1024,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            autoSaveEnabled = prefs[Keys.AUTO_SAVE_ENABLED] ?: true,
            lastActiveProjectId = prefs[Keys.LAST_ACTIVE_PROJECT_ID],
            promptHistory = promptHistory
        )
    }

    suspend fun saveServers(servers: List<ServerProfile>, activeId: String?) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SERVERS_JSON] = json.encodeToString(servers)
            if (activeId != null) {
                prefs[Keys.ACTIVE_SERVER_ID] = activeId
            } else {
                prefs.remove(Keys.ACTIVE_SERVER_ID)
            }
        }
    }

    suspend fun setActiveServer(serverId: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_SERVER_ID] = serverId
        }
    }

    suspend fun setThemePreference(theme: ThemePreference) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_PREF] = theme.name
        }
    }

    suspend fun setActiveStyleId(styleId: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_STYLE_ID] = styleId
        }
    }

    suspend fun setDefaultCanvasSize(width: Int, height: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEFAULT_WIDTH] = width.coerceIn(256, 4096)
            prefs[Keys.DEFAULT_HEIGHT] = height.coerceIn(256, 4096)
        }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.KEEP_SCREEN_ON] = enabled
        }
    }

    suspend fun setAutoSaveEnabled(enabled: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTO_SAVE_ENABLED] = enabled
        }
    }

    suspend fun setLastActiveProjectId(projectId: String?) {
        context.dataStore.edit { prefs ->
            if (projectId != null) {
                prefs[Keys.LAST_ACTIVE_PROJECT_ID] = projectId
            } else {
                prefs.remove(Keys.LAST_ACTIVE_PROJECT_ID)
            }
        }
    }

    suspend fun addPromptHistory(entry: GenerationMetadata) {
        if (!entry.hasContent) return
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.PROMPT_HISTORY_JSON]?.let { raw ->
                runCatching { json.decodeFromString<List<GenerationMetadata>>(raw) }.getOrNull()
            }.orEmpty()
            val deduped = current.filterNot {
                it.prompt == entry.prompt && it.styleName == entry.styleName && it.seed == entry.seed
            }
            val updated = (listOf(entry) + deduped).take(25)
            prefs[Keys.PROMPT_HISTORY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun clearPromptHistory() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.PROMPT_HISTORY_JSON)
        }
    }
}
