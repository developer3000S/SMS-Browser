package com.example.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.security.KeystoreCryptoManager
import com.example.domain.model.ServerConfig
import com.example.domain.repository.ConfigRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.serverSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "sms_browser_server_settings",
)

class DataStoreSettingsRepository(
  private val context: Context,
  private val cryptoManager: KeystoreCryptoManager,
) : ConfigRepository {

  private object Keys {
    val DEFAULT_DAILY_SMS = intPreferencesKey("default_daily_sms")
    val DEFAULT_DAILY_WEB = intPreferencesKey("default_daily_web")
    val DEFAULT_HOURLY_TG = intPreferencesKey("default_hourly_tg")
    val HTTP_CONNECT_SEC = intPreferencesKey("http_connect_sec")
    val HTTP_READ_SEC = intPreferencesKey("http_read_sec")
    val MAX_PAGE_SEGMENTS = intPreferencesKey("max_page_segments")
    val CIRCUIT_BREAKER_PER_MIN = intPreferencesKey("circuit_breaker_per_min")
    val DEFAULT_HOME_URL = stringPreferencesKey("default_home_url")
    val IPC_PORT = intPreferencesKey("ipc_port")
    val SERVER_PHONE = stringPreferencesKey("server_phone")
    val PIN_HASH = stringPreferencesKey("admin_pin_hash")
    val PIN_SALT = stringPreferencesKey("admin_pin_salt")
    val SERVER_AUTOSTART_ACTIVE = booleanPreferencesKey("server_autostart_active")
    val IPC_AUTH_TOKEN = stringPreferencesKey("ipc_auth_token")
  }

  override val configFlow: Flow<ServerConfig> = context.serverSettingsDataStore.data.map { prefs ->
    ServerConfig(
      defaultDailySmsLimit = prefs[Keys.DEFAULT_DAILY_SMS] ?: 50,
      defaultDailyWebLimit = prefs[Keys.DEFAULT_DAILY_WEB] ?: 40,
      defaultHourlyTgLimit = prefs[Keys.DEFAULT_HOURLY_TG] ?: 30,
      httpConnectTimeoutSec = prefs[Keys.HTTP_CONNECT_SEC] ?: 10,
      httpReadTimeoutSec = prefs[Keys.HTTP_READ_SEC] ?: 15,
      maxLogicalPageSegments = prefs[Keys.MAX_PAGE_SEGMENTS] ?: 3,
      circuitBreakerMaxSmsPerMinute = prefs[Keys.CIRCUIT_BREAKER_PER_MIN] ?: 25,
      defaultHomeUrl = prefs[Keys.DEFAULT_HOME_URL] ?: "https://example.org",
      ipcPort = prefs[Keys.IPC_PORT] ?: 8765,
      serverPhoneNumber = prefs[Keys.SERVER_PHONE] ?: "+79000000001",
    )
  }

  override suspend fun getConfig(): ServerConfig = configFlow.first()

  override suspend fun updateConfig(config: ServerConfig) {
    context.serverSettingsDataStore.edit { prefs ->
      prefs[Keys.DEFAULT_DAILY_SMS] = config.defaultDailySmsLimit.coerceIn(5, 500)
      prefs[Keys.DEFAULT_DAILY_WEB] = config.defaultDailyWebLimit.coerceIn(5, 500)
      prefs[Keys.DEFAULT_HOURLY_TG] = config.defaultHourlyTgLimit.coerceIn(5, 300)
      prefs[Keys.HTTP_CONNECT_SEC] = config.httpConnectTimeoutSec.coerceIn(3, 60)
      prefs[Keys.HTTP_READ_SEC] = config.httpReadTimeoutSec.coerceIn(5, 60)
      prefs[Keys.MAX_PAGE_SEGMENTS] = config.maxLogicalPageSegments.coerceIn(1, 6)
      prefs[Keys.CIRCUIT_BREAKER_PER_MIN] = config.circuitBreakerMaxSmsPerMinute.coerceIn(5, 120)
      prefs[Keys.DEFAULT_HOME_URL] = config.defaultHomeUrl.trim().ifEmpty { "https://example.org" }
      prefs[Keys.IPC_PORT] = config.ipcPort.coerceIn(1024, 65535)
      prefs[Keys.SERVER_PHONE] = config.serverPhoneNumber.trim().ifEmpty { "+79000000001" }
    }
  }

  suspend fun ensureDefaultPinInitialized(defaultPin: String = "1234") {
    val prefs = context.serverSettingsDataStore.data.first()
    if (prefs[Keys.PIN_HASH].isNullOrBlank()) {
      setAdminPin(defaultPin)
    }
  }

  suspend fun setAdminPin(newPin: String) {
    val (hash, salt) = cryptoManager.createSaltedPinHash(newPin)
    context.serverSettingsDataStore.edit { prefs ->
      prefs[Keys.PIN_HASH] = hash
      prefs[Keys.PIN_SALT] = salt
    }
  }

  suspend fun verifyAdminPin(candidate: String): Boolean {
    val prefs = context.serverSettingsDataStore.data.first()
    val hash = prefs[Keys.PIN_HASH] ?: return candidate == "1234"
    val salt = prefs[Keys.PIN_SALT] ?: return false
    return cryptoManager.verifyPin(candidate, hash, salt)
  }

  suspend fun setServerActive(active: Boolean) {
    context.serverSettingsDataStore.edit { prefs ->
      prefs[Keys.SERVER_AUTOSTART_ACTIVE] = active
    }
  }

  suspend fun isServerActive(): Boolean {
    return context.serverSettingsDataStore.data.first()[Keys.SERVER_AUTOSTART_ACTIVE] ?: true
  }

  private val tokenMutex = kotlinx.coroutines.sync.Mutex()

  val ipcTokenFlow: Flow<String> = context.serverSettingsDataStore.data.map { prefs ->
    prefs[Keys.IPC_AUTH_TOKEN].orEmpty()
  }

  suspend fun getOrCreateIpcToken(): String {
    val existing = context.serverSettingsDataStore.data.first()[Keys.IPC_AUTH_TOKEN]
    if (!existing.isNullOrBlank()) return existing
    tokenMutex.lock()
    return try {
      val recheck = context.serverSettingsDataStore.data.first()[Keys.IPC_AUTH_TOKEN]
      if (!recheck.isNullOrBlank()) return recheck
      val generated = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
      context.serverSettingsDataStore.edit { it[Keys.IPC_AUTH_TOKEN] = generated }
      generated
    } finally {
      tokenMutex.unlock()
    }
  }

  suspend fun setIpcToken(newToken: String): String {
    val normalized = newToken.trim().ifBlank {
      java.util.UUID.randomUUID().toString().replace("-", "").take(16)
    }
    tokenMutex.lock()
    return try {
      context.serverSettingsDataStore.edit { it[Keys.IPC_AUTH_TOKEN] = normalized }
      normalized
    } finally {
      tokenMutex.unlock()
    }
  }
}
