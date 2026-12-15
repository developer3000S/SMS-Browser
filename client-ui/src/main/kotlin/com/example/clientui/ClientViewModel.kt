package com.example.clientui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.model.IpcCommandRequest
import com.example.domain.model.IpcMessageDto
import com.example.domain.model.IpcTgAuthCodeRequest
import com.example.domain.model.IpcTgAuthPasswordRequest
import com.example.domain.model.IpcTgAuthStartRequest
import com.example.domain.model.IpcTgFilterUpdateRequest
import com.example.domain.model.TelegramChatSummary
import com.example.domain.model.TelegramSubscription
import com.example.domain.model.TgFilterMode
import com.example.domain.protocol.SmsCodec
import com.example.domain.protocol.SmsSegmentInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ParsedLinkOption(
  val index: Int,
  val label: String,
)

data class ClientUiState(
  val serverPhone: String = "+79000000001",
  val userPhone: String = "+79991234567",
  val ipcBaseUrl: String = "http://127.0.0.1:8765",
  val ipcToken: String = "",
  val inviteCodeInput: String = "",
  val urlInput: String = "https://example.org",
  val customCommand: String = "WEB OPEN https://example.org",
  val segmentInfo: SmsSegmentInfo = SmsCodec.measure("WEB OPEN https://example.org"),
  val isSending: Boolean = false,
  val serverOnline: Boolean = false,
  val statusMessage: String = "Готов к отправке команд",
  val stitchedPages: List<String> = emptyList(),
  val extractedLinks: List<ParsedLinkOption> = emptyList(),
  val messagesHistory: List<IpcMessageDto> = emptyList(),
  // Telegram 2FA & Subscriptions
  val tgPhoneInput: String = "+79991234567",
  val tgCodeInput: String = "",
  val tgPasswordInput: String = "",
  val tgAuthState: String = "DISCONNECTED",
  val tgChats: List<TelegramChatSummary> = emptyList(),
  val tgSubscriptions: List<TelegramSubscription> = emptyList(),
  val tgFilterMode: TgFilterMode = TgFilterMode.ALL,
  val keywordsText: String = "",
  val quietHoursEnabled: Boolean = false,
  val quietStartHour: Int = 23,
  val quietEndHour: Int = 7,
)

class ClientViewModel(
  private val transport: ClientGatewayTransport = HttpIpcClientTransport(),
  private val preferencesRepository: ClientPreferencesRepository? = null,
  private val initialIpcToken: String = "",
  initialServerPhone: String = "+79000000001",
  initialUserPhone: String = "+79991234567",
) : ViewModel() {

  private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var connectionPersistJob: Job? = null
  private var urlPersistJob: Job? = null
  private var filterPersistJob: Job? = null
  private var tgPhonePersistJob: Job? = null
  private var hasCustomServerPhone: Boolean = false

  private val _uiState = MutableStateFlow(
    ClientUiState(
      serverPhone = initialServerPhone,
      userPhone = initialUserPhone,
      ipcToken = initialIpcToken,
    ),
  )
  val uiState: StateFlow<ClientUiState> = _uiState.asStateFlow()

  init {
    viewModelScope.launch {
      if (preferencesRepository != null) {
        val saved = preferencesRepository.load()
        hasCustomServerPhone = saved.hasCustomServerPhone
        val resolvedToken = saved.ipcToken.ifBlank { initialIpcToken }
        val resolvedServerPhone = if (saved.hasCustomServerPhone) {
          saved.serverPhone
        } else {
          initialServerPhone.ifBlank { saved.serverPhone }
        }
        _uiState.update {
          it.copy(
            serverPhone = resolvedServerPhone,
            userPhone = saved.userPhone,
            ipcBaseUrl = saved.ipcBaseUrl,
            ipcToken = resolvedToken,
            urlInput = saved.urlInput,
            customCommand = saved.customCommand,
            segmentInfo = SmsCodec.measure(saved.customCommand),
            tgPhoneInput = saved.tgPhoneInput,
            tgFilterMode = saved.tgFilterMode,
            keywordsText = saved.keywordsText,
            quietHoursEnabled = saved.quietHoursEnabled,
            quietStartHour = saved.quietStartHour,
            quietEndHour = saved.quietEndHour,
          )
        }
        if (saved.ipcToken.isBlank() && initialIpcToken.isNotBlank()) {
          persistScope.launch {
            preferencesRepository.saveConnectionConfig(
              serverPhone = resolvedServerPhone,
              userPhone = saved.userPhone,
              ipcBaseUrl = saved.ipcBaseUrl,
              ipcToken = initialIpcToken,
              markServerPhoneCustom = saved.hasCustomServerPhone,
            )
          }
        }
      }
      refreshStatus()
    }
  }

  fun updateConnectionFields(
    serverPhone: String? = null,
    userPhone: String? = null,
    baseUrl: String? = null,
    token: String? = null,
  ) {
    if (serverPhone != null) hasCustomServerPhone = true
    _uiState.update { curr ->
      curr.copy(
        serverPhone = serverPhone ?: curr.serverPhone,
        userPhone = userPhone ?: curr.userPhone,
        ipcBaseUrl = baseUrl ?: curr.ipcBaseUrl,
        ipcToken = token ?: curr.ipcToken,
      )
    }
    scheduleConnectionPersist()
  }

  fun updateConnectionConfig(serverPhone: String, userPhone: String, baseUrl: String, token: String) {
    val cleanServerPhone = serverPhone.trim()
    val cleanUserPhone = userPhone.trim()
    val rawUrl = baseUrl.trim().ifEmpty { "http://127.0.0.1:8765" }
    val cleanBaseUrl = if (rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true)) {
      rawUrl.trimEnd('/')
    } else {
      "http://${rawUrl.trimEnd('/')}"
    }
    val cleanToken = token.trim()
    hasCustomServerPhone = true

    _uiState.update {
      it.copy(
        serverPhone = cleanServerPhone,
        userPhone = cleanUserPhone,
        ipcBaseUrl = cleanBaseUrl,
        ipcToken = cleanToken,
        statusMessage = if (cleanToken.isBlank()) {
          "Настройки сохранены (укажите IPC токен для IPC или используйте SMS)"
        } else {
          "Настройки подключения сохранены, проверка IPC..."
        },
      )
    }

    connectionPersistJob?.cancel()
    if (preferencesRepository != null) {
      persistScope.launch {
        preferencesRepository.saveConnectionConfig(
          serverPhone = cleanServerPhone,
          userPhone = cleanUserPhone,
          ipcBaseUrl = cleanBaseUrl,
          ipcToken = cleanToken,
          markServerPhoneCustom = true,
        )
      }
    }
    refreshStatus(announceSaved = true)
  }

  private fun scheduleConnectionPersist() {
    val repo = preferencesRepository ?: return
    connectionPersistJob?.cancel()
    connectionPersistJob = persistScope.launch {
      delay(250L)
      val s = _uiState.value
      repo.saveConnectionConfig(
        serverPhone = s.serverPhone,
        userPhone = s.userPhone,
        ipcBaseUrl = s.ipcBaseUrl,
        ipcToken = s.ipcToken,
        markServerPhoneCustom = hasCustomServerPhone,
      )
    }
  }

  fun updateUrlInput(url: String) {
    val cmd = if (url.isBlank()) "WEB OPEN " else "WEB OPEN ${url.trim()}"
    _uiState.update {
      it.copy(
        urlInput = url,
        customCommand = cmd,
        segmentInfo = SmsCodec.measure(cmd),
      )
    }
    scheduleUrlPersist()
  }

  fun updateCustomCommand(cmd: String) {
    _uiState.update {
      it.copy(
        customCommand = cmd,
        segmentInfo = SmsCodec.measure(cmd),
      )
    }
    scheduleUrlPersist()
  }

  private fun scheduleUrlPersist() {
    val repo = preferencesRepository ?: return
    urlPersistJob?.cancel()
    urlPersistJob = persistScope.launch {
      delay(250L)
      val s = _uiState.value
      repo.saveUrlAndCommand(s.urlInput, s.customCommand)
    }
  }

  fun updateInviteCode(code: String) {
    _uiState.update { it.copy(inviteCodeInput = code) }
  }

  fun updateTgAuthFields(phone: String? = null, code: String? = null, password: String? = null) {
    _uiState.update { s ->
      s.copy(
        tgPhoneInput = phone ?: s.tgPhoneInput,
        tgCodeInput = code ?: s.tgCodeInput,
        tgPasswordInput = password ?: s.tgPasswordInput,
      )
    }
    if (phone != null && preferencesRepository != null) {
      tgPhonePersistJob?.cancel()
      tgPhonePersistJob = persistScope.launch {
        delay(250L)
        preferencesRepository.saveTelegramPhone(phone)
      }
    }
  }

  fun updateFilterDraft(
    mode: TgFilterMode? = null,
    keywords: String? = null,
    quietEnabled: Boolean? = null,
    quietStart: Int? = null,
    quietEnd: Int? = null,
  ) {
    _uiState.update { s ->
      s.copy(
        tgFilterMode = mode ?: s.tgFilterMode,
        keywordsText = keywords ?: s.keywordsText,
        quietHoursEnabled = quietEnabled ?: s.quietHoursEnabled,
        quietStartHour = (quietStart ?: s.quietStartHour).coerceIn(0, 23),
        quietEndHour = (quietEnd ?: s.quietEndHour).coerceIn(0, 23),
      )
    }
    if (preferencesRepository != null) {
      filterPersistJob?.cancel()
      filterPersistJob = persistScope.launch {
        delay(200L)
        val s = _uiState.value
        preferencesRepository.saveFilterSettings(
          mode = s.tgFilterMode,
          keywordsText = s.keywordsText,
          quietHoursEnabled = s.quietHoursEnabled,
          quietStartHour = s.quietStartHour,
          quietEndHour = s.quietEndHour,
        )
      }
    }
  }

  fun refreshStatus(announceSaved: Boolean = false) {
    val s = _uiState.value
    if (s.ipcToken.isBlank()) {
      if (announceSaved) {
        _uiState.update { it.copy(serverOnline = false, statusMessage = "Настройки сохранены (IPC токен не задан)") }
      }
      return
    }
    viewModelScope.launch {
      transport.getServerStatus(s.ipcBaseUrl, s.ipcToken).onSuccess { status ->
        _uiState.update { curr ->
          val nextServerPhone = if (!hasCustomServerPhone && status.serverPhone.isNotBlank()) {
            status.serverPhone
          } else {
            curr.serverPhone
          }
          curr.copy(
            serverOnline = status.running,
            serverPhone = nextServerPhone,
            statusMessage = "IPC подключен | Активных пользователей: ${status.activeUsers} | TG: ${status.activeTgSessions}",
          )
        }
        refreshMessages()
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            serverOnline = false,
            statusMessage = if (announceSaved) {
              "Настройки сохранены • IPC недоступен: ${err.message}"
            } else {
              "IPC недоступен: ${err.message}"
            },
          )
        }
      }
    }
  }

  fun executeCommandViaIpc(command: String, appendToReader: Boolean = false) {
    val s = _uiState.value
    if (command.isBlank()) return
    _uiState.update {
      it.copy(
        isSending = true,
        customCommand = command,
        segmentInfo = SmsCodec.measure(command),
      )
    }
    viewModelScope.launch {
      transport.sendCommand(
        s.ipcBaseUrl,
        s.ipcToken,
        IpcCommandRequest(senderPhone = s.userPhone, commandText = command),
      ).onSuccess { resp ->
        val incomingText = resp.replyChunks.joinToString("\n")
        val parsedLinks = extractLinksFromReply(incomingText)
        _uiState.update { curr ->
          val updatedPages = if (appendToReader && resp.replyChunks.isNotEmpty()) {
            curr.stitchedPages + resp.replyChunks
          } else if (resp.replyChunks.isNotEmpty()) {
            resp.replyChunks
          } else {
            curr.stitchedPages
          }
          curr.copy(
            isSending = false,
            serverOnline = true,
            statusMessage = "${resp.statusMessage} (${resp.encoding}, ${resp.totalSegments} сегм.)",
            stitchedPages = updatedPages,
            extractedLinks = if (parsedLinks.isNotEmpty()) parsedLinks else curr.extractedLinks,
          )
        }
        refreshMessages()
        if (command.startsWith("TG", ignoreCase = true)) {
          loadTelegramChats()
        }
      }.onFailure { err ->
        _uiState.update {
          it.copy(
            isSending = false,
            statusMessage = "Ошибка отправки: ${err.message}. Можно отправить через SMS-приложение.",
          )
        }
      }
    }
  }

  fun sendDirectSmsCommand(context: Context, command: String) {
    val sent = SystemSmsIntentLauncher.sendDirectViaSmsManager(context, _uiState.value.serverPhone, command)
    if (sent) {
      _uiState.update {
        it.copy(statusMessage = "SMS-команда отправлена напрямую через SmsManager на ${_uiState.value.serverPhone}")
      }
    } else {
      launchSystemSmsForCommand(context, command)
    }
  }

  fun launchSystemSmsForCommand(context: Context, command: String) {
    val ok = SystemSmsIntentLauncher.openSmsComposer(context, _uiState.value.serverPhone, command)
    _uiState.update {
      it.copy(
        statusMessage = if (ok) "Открыто системное SMS-приложение для отправки" else "На устройстве не найдено SMS-приложение",
      )
    }
  }

  fun refreshMessages() {
    val s = _uiState.value
    if (s.ipcToken.isBlank()) return
    viewModelScope.launch {
      transport.fetchMessages(s.ipcBaseUrl, s.ipcToken, s.userPhone).onSuccess { list ->
        _uiState.update { it.copy(messagesHistory = list) }
      }
    }
  }

  fun startTelegramAuth() {
    val s = _uiState.value
    viewModelScope.launch {
      transport.startTelegramAuth(
        s.ipcBaseUrl,
        s.ipcToken,
        IpcTgAuthStartRequest(userPhone = s.userPhone, tgPhone = s.tgPhoneInput),
      ).onSuccess { resp ->
        _uiState.update { it.copy(tgAuthState = resp.authState, statusMessage = resp.message) }
      }.onFailure { e ->
        _uiState.update { it.copy(statusMessage = "Ошибка старта TG: ${e.message}") }
      }
    }
  }

  fun submitTelegramCode() {
    val s = _uiState.value
    viewModelScope.launch {
      transport.submitTelegramCode(
        s.ipcBaseUrl,
        s.ipcToken,
        IpcTgAuthCodeRequest(userPhone = s.userPhone, code = s.tgCodeInput),
      ).onSuccess { resp ->
        _uiState.update { it.copy(tgAuthState = resp.authState, statusMessage = resp.message, tgCodeInput = "") }
        if (resp.authState == "READY") loadTelegramChats()
      }.onFailure { e ->
        _uiState.update { it.copy(statusMessage = "Ошибка кода TG: ${e.message}") }
      }
    }
  }

  fun submitTelegramPassword() {
    val s = _uiState.value
    viewModelScope.launch {
      transport.submitTelegramPassword(
        s.ipcBaseUrl,
        s.ipcToken,
        IpcTgAuthPasswordRequest(userPhone = s.userPhone, password = s.tgPasswordInput),
      ).onSuccess { resp ->
        _uiState.update { it.copy(tgAuthState = resp.authState, statusMessage = resp.message, tgPasswordInput = "") }
        if (resp.authState == "READY") loadTelegramChats()
      }.onFailure { e ->
        _uiState.update { it.copy(statusMessage = "Ошибка 2FA пароля: ${e.message}") }
      }
    }
  }

  fun loadTelegramChats() {
    val s = _uiState.value
    if (s.ipcToken.isBlank()) return
    viewModelScope.launch {
      transport.getTelegramChats(s.ipcBaseUrl, s.ipcToken, s.userPhone).onSuccess { resp ->
        _uiState.update {
          it.copy(
            tgChats = resp.chats,
            tgSubscriptions = resp.subscriptions,
            tgAuthState = if (resp.chats.isNotEmpty()) "READY" else it.tgAuthState,
          )
        }
      }
    }
  }

  fun saveTelegramFilters() {
    val s = _uiState.value
    filterPersistJob?.cancel()
    if (preferencesRepository != null) {
      persistScope.launch {
        preferencesRepository.saveFilterSettings(
          mode = s.tgFilterMode,
          keywordsText = s.keywordsText,
          quietHoursEnabled = s.quietHoursEnabled,
          quietStartHour = s.quietStartHour,
          quietEndHour = s.quietEndHour,
        )
      }
    }
    val keywords = s.keywordsText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    viewModelScope.launch {
      transport.updateTelegramFilters(
        s.ipcBaseUrl,
        s.ipcToken,
        IpcTgFilterUpdateRequest(
          userPhone = s.userPhone,
          filterMode = s.tgFilterMode.name,
          keywords = keywords,
          quietHoursStart = if (s.quietHoursEnabled) s.quietStartHour else null,
          quietHoursEnd = if (s.quietHoursEnabled) s.quietEndHour else null,
        ),
      ).onSuccess {
        _uiState.update { it.copy(statusMessage = "Фильтры и тихие часы сохранены локально и на сервере") }
      }.onFailure { e ->
        _uiState.update { it.copy(statusMessage = "Сохранено локально • Ошибка отправки на сервер: ${e.message}") }
      }
    }
  }

  private fun extractLinksFromReply(text: String): List<ParsedLinkOption> {
    val regex = Regex("^(\\d+)\\.\\s+(.+)$", RegexOption.MULTILINE)
    if (!text.contains("Ссылки (")) return emptyList()
    return regex.findAll(text).mapNotNull { m ->
      val idx = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
      val label = m.groupValues[2].trim()
      ParsedLinkOption(idx, label)
    }.toList()
  }

  class Factory(
    private val context: Context? = null,
    private val ipcToken: String = "",
    private val serverPhone: String = "+79000000001",
    private val userPhone: String = "+79991234567",
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      val repo = context?.let { ClientPreferencesRepository(it.applicationContext) }
      return ClientViewModel(
        preferencesRepository = repo,
        initialIpcToken = ipcToken,
        initialServerPhone = serverPhone,
        initialUserPhone = userPhone,
      ) as T
    }
  }
}
