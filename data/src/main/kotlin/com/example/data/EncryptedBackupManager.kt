package com.example.data

import android.content.Context
import android.net.Uri
import com.example.core.database.SmsBrowserDatabase
import com.example.core.database.UserEntity
import com.example.core.database.UserServiceEntity
import com.example.core.security.KeystoreCryptoManager
import com.example.core.settings.DataStoreSettingsRepository
import com.example.domain.model.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BackupUserDto(
  val phoneE164: String,
  val status: String,
  val createdAt: Long,
  val dailySmsLimit: Int,
  val webEnabled: Boolean,
  val tgEnabled: Boolean,
  val tgFilterMode: String,
  val keywordsJson: String,
  val dailyWebLimit: Int,
  val hourlyTgLimit: Int,
)

@Serializable
data class EncryptedBackupPayload(
  val version: Int = 1,
  val exportedAt: Long,
  val config: ServerConfig,
  val users: List<BackupUserDto>,
)

class EncryptedBackupManager(
  private val context: Context,
  private val database: SmsBrowserDatabase,
  private val settingsRepository: DataStoreSettingsRepository,
  private val cryptoManager: KeystoreCryptoManager,
) {
  private val json = Json { ignoreUnknownKeys = true }

  suspend fun exportEncryptedBackup(destinationUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
    runCatching {
      val users = database.userDao().getAllSync()
      val userDtos = users.map { u ->
        val svc = database.userServiceDao().findByUserId(u.id)
        BackupUserDto(
          phoneE164 = u.phoneE164,
          status = u.status,
          createdAt = u.createdAt,
          dailySmsLimit = u.dailySmsLimit,
          webEnabled = svc?.webEnabled ?: true,
          tgEnabled = svc?.tgEnabled ?: true,
          tgFilterMode = svc?.tgFilterMode ?: "ALL",
          keywordsJson = svc?.keywordsJson ?: "[]",
          dailyWebLimit = svc?.dailyWebLimit ?: 40,
          hourlyTgLimit = svc?.hourlyTgLimit ?: 30,
        )
      }
      val payload = EncryptedBackupPayload(
        exportedAt = System.currentTimeMillis(),
        config = settingsRepository.getConfig(),
        users = userDtos,
      )
      val plaintext = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
      val encrypted = cryptoManager.encrypt(plaintext)
      context.contentResolver.openOutputStream(destinationUri)?.use { out ->
        out.write(encrypted.toByteArray(Charsets.UTF_8))
      } ?: error("Не удалось открыть поток записи для SAF URI")
      userDtos.size
    }
  }

  suspend fun importEncryptedBackup(sourceUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
    runCatching {
      val encrypted = context.contentResolver.openInputStream(sourceUri)?.use { input ->
        input.readBytes().toString(Charsets.UTF_8)
      } ?: error("Не удалось прочитать файл резервной копии")

      val plaintext = cryptoManager.decrypt(encrypted).toString(Charsets.UTF_8)
      val payload = json.decodeFromString<EncryptedBackupPayload>(plaintext)
      settingsRepository.updateConfig(payload.config)

      var restored = 0
      for (dto in payload.users) {
        val existing = database.userDao().findByPhone(dto.phoneE164)
        val userId = if (existing == null) {
          database.userDao().insert(
            UserEntity(
              phoneE164 = dto.phoneE164,
              status = dto.status,
              createdAt = dto.createdAt,
              dailySmsLimit = dto.dailySmsLimit,
            ),
          )
        } else {
          database.userDao().upsert(
            existing.copy(status = dto.status, dailySmsLimit = dto.dailySmsLimit),
          )
          existing.id
        }
        database.userServiceDao().upsert(
          UserServiceEntity(
            userId = userId,
            webEnabled = dto.webEnabled,
            tgEnabled = dto.tgEnabled,
            tgFilterMode = dto.tgFilterMode,
            keywordsJson = dto.keywordsJson,
            quietStartHour = null,
            quietEndHour = null,
            dailyWebLimit = dto.dailyWebLimit,
            hourlyTgLimit = dto.hourlyTgLimit,
          ),
        )
        restored++
      }
      restored
    }
  }
}
