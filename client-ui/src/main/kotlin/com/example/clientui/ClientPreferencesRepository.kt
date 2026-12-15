package com.example.clientui

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.TgFilterMode
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val Context.clientSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "sms_browser_client_settings",
)

data class PersistedClientSettings(
  val serverPhone: String = "+79000000001",
  val userPhone: String = "+79991234567",
  val ipcBaseUrl: String = "http://127.0.0.1:8765",
  val ipcToken: String = "",
  val urlInput: String = "https://example.org",
  val customCommand: String = "WEB OPEN https://example.org",
  val tgPhoneInput: String = "+79991234567",
  val tgFilterMode: TgFilterMode = TgFilterMode.ALL,
  val keywordsText: String = "",
  val quietHoursEnabled: Boolean = false,
  val quietStartHour: Int = 23,
  val quietEndHour: Int = 7,
  val hasCustomServerPhone: Boolean = false,
)

class ClientPreferencesRepository(context: Context) {
  private val appContext = context.applicationContext

  private object Keys {
    val SERVER_PHONE = stringPreferencesKey("client_server_phone")
    val USER_PHONE = stringPreferencesKey("client_user_phone")
    val IPC_BASE_URL = stringPreferencesKey("client_ipc_base_url")
    val IPC_TOKEN = stringPreferencesKey("client_ipc_token")
    val URL_INPUT = stringPreferencesKey("client_url_input")
    val CUSTOM_COMMAND = stringPreferencesKey("client_custom_command")
    val TG_PHONE_INPUT = stringPreferencesKey("client_tg_phone_input")
    val TG_FILTER_MODE = stringPreferencesKey("client_tg_filter_mode")
    val KEYWORDS_TEXT = stringPreferencesKey("client_keywords_text")
    val QUIET_HOURS_ENABLED = booleanPreferencesKey("client_quiet_hours_enabled")
    val QUIET_START_HOUR = intPreferencesKey("client_quiet_start_hour")
    val QUIET_END_HOUR = intPreferencesKey("client_quiet_end_hour")
    val HAS_CUSTOM_SERVER_PHONE = booleanPreferencesKey("client_has_custom_server_phone")
  }

  suspend fun load(): PersistedClientSettings {
    val prefs = appContext.clientSettingsDataStore.data.first()
    val modeName = prefs[Keys.TG_FILTER_MODE]
    val mode = modeName?.let { runCatching { TgFilterMode.valueOf(it) }.getOrNull() } ?: TgFilterMode.ALL
    return PersistedClientSettings(
      serverPhone = prefs[Keys.SERVER_PHONE] ?: "+79000000001",
      userPhone = prefs[Keys.USER_PHONE] ?: "+79991234567",
      ipcBaseUrl = prefs[Keys.IPC_BASE_URL] ?: "http://127.0.0.1:8765",
      ipcToken = prefs[Keys.IPC_TOKEN] ?: "",
      urlInput = prefs[Keys.URL_INPUT] ?: "https://example.org",
      customCommand = prefs[Keys.CUSTOM_COMMAND] ?: "WEB OPEN https://example.org",
      tgPhoneInput = prefs[Keys.TG_PHONE_INPUT] ?: "+79991234567",
      tgFilterMode = mode,
      keywordsText = prefs[Keys.KEYWORDS_TEXT] ?: "",
      quietHoursEnabled = prefs[Keys.QUIET_HOURS_ENABLED] ?: false,
      quietStartHour = (prefs[Keys.QUIET_START_HOUR] ?: 23).coerceIn(0, 23),
      quietEndHour = (prefs[Keys.QUIET_END_HOUR] ?: 7).coerceIn(0, 23),
      hasCustomServerPhone = prefs[Keys.HAS_CUSTOM_SERVER_PHONE] ?: false,
    )
  }

  suspend fun saveConnectionConfig(
    serverPhone: String,
    userPhone: String,
    ipcBaseUrl: String,
    ipcToken: String,
    markServerPhoneCustom: Boolean = true,
  ) {
    withContext(NonCancellable) {
      appContext.clientSettingsDataStore.edit { prefs ->
        prefs[Keys.SERVER_PHONE] = serverPhone.trim()
        prefs[Keys.USER_PHONE] = userPhone.trim()
        prefs[Keys.IPC_BASE_URL] = ipcBaseUrl.trim()
        prefs[Keys.IPC_TOKEN] = ipcToken.trim()
        if (markServerPhoneCustom) {
          prefs[Keys.HAS_CUSTOM_SERVER_PHONE] = true
        }
      }
    }
  }

  suspend fun saveUrlAndCommand(urlInput: String, customCommand: String) {
    withContext(NonCancellable) {
      appContext.clientSettingsDataStore.edit { prefs ->
        prefs[Keys.URL_INPUT] = urlInput
        prefs[Keys.CUSTOM_COMMAND] = customCommand
      }
    }
  }

  suspend fun saveTelegramPhone(tgPhone: String) {
    withContext(NonCancellable) {
      appContext.clientSettingsDataStore.edit { prefs ->
        prefs[Keys.TG_PHONE_INPUT] = tgPhone
      }
    }
  }

  suspend fun saveFilterSettings(
    mode: TgFilterMode,
    keywordsText: String,
    quietHoursEnabled: Boolean,
    quietStartHour: Int,
    quietEndHour: Int,
  ) {
    withContext(NonCancellable) {
      appContext.clientSettingsDataStore.edit { prefs ->
        prefs[Keys.TG_FILTER_MODE] = mode.name
        prefs[Keys.KEYWORDS_TEXT] = keywordsText
        prefs[Keys.QUIET_HOURS_ENABLED] = quietHoursEnabled
        prefs[Keys.QUIET_START_HOUR] = quietStartHour.coerceIn(0, 23)
        prefs[Keys.QUIET_END_HOUR] = quietEndHour.coerceIn(0, 23)
      }
    }
  }
}
