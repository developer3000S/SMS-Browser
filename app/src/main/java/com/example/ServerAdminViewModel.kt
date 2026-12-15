package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.InviteCode
import com.example.domain.model.ServerConfig
import com.example.domain.model.ServerHealthSnapshot
import com.example.domain.model.SmsDirection
import com.example.domain.model.SmsMessageRecord
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.TelegramAccountSession
import com.example.domain.model.TelegramMessageItem
import com.example.domain.model.UserServicePermissions
import com.example.domain.model.UserStatus
import com.example.domain.model.UserWithPermissions
import com.example.domain.protocol.IncomingSmsPart
import com.example.domain.protocol.PhoneNormalizer
import com.example.service.ServerForegroundService
import com.example.service.ServerRuntimeBridge
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AdminLockState(
  val isUnlocked: Boolean = false,
  val pinError: String? = null,
  val statusBanner: String? = null,
)

class ServerAdminViewModel(
  private val appContext: Context,
  private val container: ServerContainer,
) : ViewModel() {

  private val _lockState = MutableStateFlow(AdminLockState())
  val lockState: StateFlow<AdminLockState> = _lockState.asStateFlow()

  private val _smsPermissionsGranted = MutableStateFlow(checkSmsPermissions())
  val smsPermissionsGranted: StateFlow<Boolean> = _smsPermissionsGranted.asStateFlow()

  private val _hardwareSmsEnabled = MutableStateFlow(container.smsGateway.useHardwareSmsManager)
  val hardwareSmsEnabled: StateFlow<Boolean> = _hardwareSmsEnabled.asStateFlow()

  private val _tickerMs = MutableStateFlow(System.currentTimeMillis())

  val users: StateFlow<List<UserWithPermissions>> = container.userRepository
    .observeUsersWithPermissions()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val invites: StateFlow<List<InviteCode>> = container.inviteRepository
    .observeInvites()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val messages: StateFlow<List<SmsMessageRecord>> = container.smsMessageRepository
    .observeMessages()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val queue: StateFlow<List<SmsQueueItem>> = container.smsQueueRepository
    .observeQueue()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val tgAccounts: StateFlow<List<TelegramAccountSession>> = container.telegramRepository
    .observeAccounts()
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val auditLogs: StateFlow<List<AuditLogEntry>> = container.auditLogRepository
    .observeRecent(50)
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val config: StateFlow<ServerConfig> = container.settingsRepository.configFlow
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ServerConfig())

  val ipcToken: StateFlow<String> = container.settingsRepository.ipcTokenFlow
    .stateIn(viewModelScope, SharingStarted.Eagerly, container.ipcToken)

  val health: StateFlow<ServerHealthSnapshot> = combine(
    ServerRuntimeBridge.isServiceRunning,
    container.telemetryMonitor.status,
    messages,
    queue,
    tgAccounts,
  ) { running, radio, msgs, q, tgList ->
    val now = System.currentTimeMillis()
    val dayStart = now - (now % 86_400_000L)
    val inToday = msgs.filter { it.direction == SmsDirection.IN && it.timestamp >= dayStart }
      .sumOf { it.segmentsCount }
    val outToday = msgs.filter { it.direction == SmsDirection.OUT && it.timestamp >= dayStart }
      .sumOf { it.segmentsCount }
    val pending = q.count { it.status.name == "PENDING" }
    val activeTg = tgList.count { it.authState.name == "READY" }
    val cfg = config.value
    ServerHealthSnapshot(
      isRunning = running,
      startedAt = ServerRuntimeBridge.startedAtMs.value,
      isOnline = radio.isInternetConnected,
      simStateLabel = "${radio.simStateLabel} • ${radio.transportLabel}",
      signalBars = radio.signalBars,
      inboundToday = inToday,
      outboundToday = outToday,
      pendingQueueCount = pending,
      webEngineReady = radio.isInternetConnected,
      activeTdLibSessions = activeTg,
      circuitBreakerTripped = container.quotaGuard.isCircuitBreakerTripped(cfg.circuitBreakerMaxSmsPerMinute),
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ServerHealthSnapshot())

  val currentTimeMs: StateFlow<Long> = _tickerMs.asStateFlow()

  init {
    viewModelScope.launch {
      val token = container.settingsRepository.getOrCreateIpcToken()
      container.ipcToken = token
    }
    viewModelScope.launch {
      while (true) {
        delay(1000L)
        _tickerMs.value = System.currentTimeMillis()
      }
    }
  }

  fun unlockWithPin(pin: String) {
    viewModelScope.launch {
      val ok = container.settingsRepository.verifyAdminPin(pin)
      if (ok) {
        _lockState.update { it.copy(isUnlocked = true, pinError = null) }
        container.auditLogRepository.log("ADMIN", "LOGIN_PIN", "Администратор разблокировал консоль")
      } else {
        _lockState.update { it.copy(pinError = "Неверный PIN-код") }
      }
    }
  }

  fun unlockWithBiometric() {
    _lockState.update { it.copy(isUnlocked = true, pinError = null) }
    viewModelScope.launch {
      container.auditLogRepository.log("ADMIN", "LOGIN_BIOMETRIC", "Вход по биометрии")
    }
  }

  fun lockConsole() {
    _lockState.update { it.copy(isUnlocked = false, pinError = null) }
  }

  fun clearBanner() {
    _lockState.update { it.copy(statusBanner = null) }
  }

  fun toggleForegroundService(start: Boolean) {
    if (start) {
      ServerForegroundService.start(appContext)
    } else {
      ServerForegroundService.stop(appContext)
    }
  }

  fun refreshSmsPermissions() {
    _smsPermissionsGranted.value = checkSmsPermissions()
  }

  fun toggleHardwareSmsMode(enabled: Boolean) {
    container.smsGateway.useHardwareSmsManager = enabled
    _hardwareSmsEnabled.value = enabled
    _lockState.update {
      it.copy(
        statusBanner = if (enabled) {
          "Включён аппаратный режим SmsManager + SMS_RECEIVED"
        } else {
          "Включён локальный тестовый режим шлюза"
        },
      )
    }
  }

  private fun checkSmsPermissions(): Boolean {
    val receive = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECEIVE_SMS) ==
      PackageManager.PERMISSION_GRANTED
    val send = ContextCompat.checkSelfPermission(appContext, Manifest.permission.SEND_SMS) ==
      PackageManager.PERMISSION_GRANTED
    val read = ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_SMS) ==
      PackageManager.PERMISSION_GRANTED
    return receive && send && read
  }

  fun generateInvite(targetPhoneRaw: String) {
    viewModelScope.launch {
      val normalized = targetPhoneRaw.takeIf { it.isNotBlank() }?.let { PhoneNormalizer.normalize(it) }
      if (targetPhoneRaw.isNotBlank() && normalized == null) {
        _lockState.update { it.copy(statusBanner = "Некорректный формат E.164 для телефона") }
        return@launch
      }
      val code = "INV-" + UUID.randomUUID().toString().uppercase().take(6)
      container.inviteRepository.createInvite(code, normalized, ttlHours = 24)
      container.auditLogRepository.log("ADMIN", "INVITE_CREATED", "Код $code (target=${normalized ?: "ANY"})")
      _lockState.update { it.copy(statusBanner = "Создан инвайт-код: $code (24ч)") }
    }
  }

  fun toggleUserBlock(userId: Long, current: UserStatus) {
    viewModelScope.launch {
      val next = if (current == UserStatus.ACTIVE) UserStatus.BLOCKED else UserStatus.ACTIVE
      container.userRepository.updateUserStatus(userId, next)
      container.auditLogRepository.log("ADMIN", "USER_STATUS", "userId=$userId -> ${next.name}")
    }
  }

  fun updateUserPermissions(perms: UserServicePermissions, dailySmsLimit: Int) {
    viewModelScope.launch {
      container.userRepository.updatePermissions(perms)
      container.userRepository.updateDailySmsLimit(perms.userId, dailySmsLimit)
      container.auditLogRepository.log("ADMIN", "USER_PERMS", "Updated quotas/perms for userId=${perms.userId}")
      _lockState.update { it.copy(statusBanner = "Права и квоты обновлены") }
    }
  }

  fun simulateInboundSms(senderRaw: String, body: String, splitMultipart: Boolean) {
    viewModelScope.launch {
      if (!splitMultipart || body.length < 16) {
        val resp = container.smsGateway.processInboundPart(
          IncomingSmsPart(
            senderRaw = senderRaw,
            body = body,
            timestampMs = System.currentTimeMillis(),
          ),
        )
        _lockState.update { it.copy(statusBanner = "Шлюз: ${resp.statusMessage}") }
      } else {
        val mid = body.length / 2
        val ref = (System.currentTimeMillis() and 0xFF).toInt()
        val ts = System.currentTimeMillis()
        container.smsGateway.processInboundPart(
          IncomingSmsPart(senderRaw, body.substring(0, mid), ts, referenceNumber = ref, partIndex = 1, totalParts = 2),
        )
        val resp = container.smsGateway.processInboundPart(
          IncomingSmsPart(senderRaw, body.substring(mid), ts, referenceNumber = ref, partIndex = 2, totalParts = 2),
        )
        _lockState.update { it.copy(statusBanner = "Multipart (2 части) собран: ${resp.statusMessage}") }
      }
    }
  }

  fun dispatchQueueNow() {
    viewModelScope.launch {
      val count = container.queueDispatcher.dispatchNextBatch(10)
      _lockState.update { it.copy(statusBanner = "Обработано из очереди: $count") }
    }
  }

  fun startTelegramAuth(userId: Long, tgPhone: String) {
    viewModelScope.launch {
      val root = container.tdClientGateway.rootSessionsDirectory().absolutePath
      val session = container.telegramEngine.startAuth(userId, root, tgPhone)
      container.auditLogRepository.log("ADMIN", "TG_AUTH_START", "userId=$userId -> ${session.authState}")
      _lockState.update { it.copy(statusBanner = "Telegram auth: ${session.authState}") }
    }
  }

  fun submitTelegramCode(userId: Long, code: String) {
    viewModelScope.launch {
      val session = container.telegramEngine.submitCode(userId, code)
      _lockState.update { it.copy(statusBanner = "Telegram code -> ${session?.authState ?: "ERROR"}") }
    }
  }

  fun submitTelegramPassword(userId: Long, password: String) {
    viewModelScope.launch {
      val session = container.telegramEngine.submitPassword(userId, password)
      _lockState.update { it.copy(statusBanner = "Telegram 2FA -> ${session?.authState ?: "ERROR"}") }
    }
  }

  fun reconnectTelegram(userId: Long) {
    viewModelScope.launch {
      val s = container.telegramEngine.reconnectSession(userId)
      _lockState.update { it.copy(statusBanner = "Переподключено: ${s?.authState}") }
    }
  }

  fun resetTelegram(userId: Long) {
    viewModelScope.launch {
      container.telegramEngine.resetSession(userId)
      container.auditLogRepository.log("ADMIN", "TG_SESSION_RESET", "Reset session for userId=$userId")
      _lockState.update { it.copy(statusBanner = "Сессия Telegram сброшена") }
    }
  }

  fun injectTestTelegramMessage(userId: Long, chatId: Long, text: String) {
    viewModelScope.launch {
      container.tdClientGateway.injectIncomingUpdateForTest(
        targetUserId = userId,
        message = TelegramMessageItem(
          messageId = System.currentTimeMillis(),
          chatId = chatId,
          chatTitle = "Чат #$chatId",
          senderName = "Коллега",
          text = text,
          timestamp = System.currentTimeMillis(),
        ),
      )
      container.queueDispatcher.dispatchNextBatch(5)
      _lockState.update { it.copy(statusBanner = "Событие UpdateNewMessage отправлено в фильтр userId=$userId") }
    }
  }

  fun saveConfig(updated: ServerConfig) {
    viewModelScope.launch {
      container.settingsRepository.updateConfig(updated)
      container.auditLogRepository.log("ADMIN", "CONFIG_UPDATED", "Обновлены лимиты/таймауты сервера")
      _lockState.update { it.copy(statusBanner = "Настройки сервера сохранены") }
    }
  }

  fun changeAdminPin(newPin: String) {
    if (newPin.length < 4) {
      _lockState.update { it.copy(statusBanner = "PIN должен содержать минимум 4 цифры") }
      return
    }
    viewModelScope.launch {
      container.settingsRepository.setAdminPin(newPin)
      container.auditLogRepository.log("ADMIN", "PIN_CHANGED", "Администратор сменил PIN-код")
      _lockState.update { it.copy(statusBanner = "PIN-код администратора обновлён") }
    }
  }

  fun exportBackup(uri: Uri) {
    viewModelScope.launch {
      container.backupManager.exportEncryptedBackup(uri).onSuccess { count ->
        container.auditLogRepository.log("ADMIN", "BACKUP_EXPORT", "Exported $count users encrypted via Keystore")
        _lockState.update { it.copy(statusBanner = "Зашифрованный бэкап сохранён ($count польз.)") }
      }.onFailure { err ->
        _lockState.update { it.copy(statusBanner = "Ошибка экспорта: ${err.message}") }
      }
    }
  }

  fun importBackup(uri: Uri) {
    viewModelScope.launch {
      container.backupManager.importEncryptedBackup(uri).onSuccess { count ->
        container.auditLogRepository.log("ADMIN", "BACKUP_IMPORT", "Restored $count users from encrypted backup")
        _lockState.update { it.copy(statusBanner = "Восстановлено из бэкапа: $count польз.") }
      }.onFailure { err ->
        _lockState.update { it.copy(statusBanner = "Ошибка импорта: ${err.message}") }
      }
    }
  }

  fun updateIpcToken(newToken: String) {
    val trimmed = newToken.trim()
    if (trimmed.length < 4) {
      _lockState.update { it.copy(statusBanner = "IPC токен должен содержать минимум 4 символа") }
      return
    }
    viewModelScope.launch {
      val saved = container.setOrGenerateIpcToken(trimmed)
      container.auditLogRepository.log("ADMIN", "IPC_TOKEN_UPDATED", "Администратор обновил IPC токен")
      _lockState.update { it.copy(statusBanner = "IPC токен установлен: $saved") }
    }
  }

  fun regenerateIpcToken() {
    viewModelScope.launch {
      val generated = container.setOrGenerateIpcToken(null)
      container.auditLogRepository.log("ADMIN", "IPC_TOKEN_REGENERATED", "Сгенерирован новый IPC токен")
      _lockState.update { it.copy(statusBanner = "Сгенерирован новый IPC токен: $generated") }
    }
  }

  fun getIpcToken(): String = ipcToken.value.ifBlank { container.ipcToken }

  class Factory(
    private val context: Context,
    private val container: ServerContainer,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return ServerAdminViewModel(context.applicationContext, container) as T
    }
  }
}
