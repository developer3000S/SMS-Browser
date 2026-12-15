package com.example

import android.app.Application
import android.content.Context
import com.example.core.database.SmsBrowserDatabase
import com.example.core.security.KeystoreCryptoManager
import com.example.core.settings.DataStoreSettingsRepository
import com.example.core.telemetry.ServerTelemetryMonitor
import com.example.data.EncryptedBackupManager
import com.example.data.RoomAuditLogRepository
import com.example.data.RoomInviteRepository
import com.example.data.RoomSmsMessageRepository
import com.example.data.RoomSmsQueueRepository
import com.example.data.RoomTelegramRepository
import com.example.data.RoomUserRepository
import com.example.data.RoomWebSessionRepository
import com.example.domain.protocol.MultipartSmsAssembler
import com.example.domain.security.QuotaGuard
import com.example.domain.security.SsrfValidator
import com.example.domain.usecase.CommandProcessorUseCase
import com.example.domain.usecase.InternetEngine
import com.example.domain.usecase.SmsQueueDispatcher
import com.example.domain.usecase.TelegramEngine
import com.example.integrations.http.JsoupHtmlContentExtractor
import com.example.integrations.http.SsrfGuardedOkHttpFetcher
import com.example.integrations.ipc.LocalIpcHttpServer
import com.example.integrations.telegram.IsolatedTdLibSessionManager
import com.example.service.CompliantSmsGateway
import com.example.service.DirectSmsTransport
import com.example.service.ServerForegroundService
import com.example.service.ServerRuntimeBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ServerContainer(context: Context) {
  val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  val database = SmsBrowserDatabase.build(context)
  val cryptoManager = KeystoreCryptoManager()
  val settingsRepository = DataStoreSettingsRepository(context, cryptoManager)
  val telemetryMonitor = ServerTelemetryMonitor(context)

  val userRepository = RoomUserRepository(
    database.userDao(),
    database.userServiceDao(),
    database.smsMessageDao(),
  )
  val inviteRepository = RoomInviteRepository(database.inviteDao())
  val smsMessageRepository = RoomSmsMessageRepository(database.smsMessageDao())
  val smsQueueRepository = RoomSmsQueueRepository(database.smsQueueDao())
  val webSessionRepository = RoomWebSessionRepository(
    database.webSessionDao(),
    database.webHistoryDao(),
  )
  val telegramRepository = RoomTelegramRepository(
    database.telegramAccountDao(),
    database.telegramSubscriptionDao(),
  )
  val auditLogRepository = RoomAuditLogRepository(database.auditLogDao())

  val ssrfValidator = SsrfValidator()
  val httpFetcher = SsrfGuardedOkHttpFetcher(ssrfValidator)
  val htmlExtractor = JsoupHtmlContentExtractor()
  val internetEngine = InternetEngine(
    ssrfValidator = ssrfValidator,
    httpFetcher = httpFetcher,
    htmlExtractor = htmlExtractor,
    webSessionRepository = webSessionRepository,
    configRepository = settingsRepository,
  )

  val tdClientGateway = IsolatedTdLibSessionManager(context, cryptoManager)
  val quotaGuard = QuotaGuard()
  val telegramEngine = TelegramEngine(
    tdClientGateway = tdClientGateway,
    telegramRepository = telegramRepository,
    userRepository = userRepository,
    smsQueueRepository = smsQueueRepository,
    configRepository = settingsRepository,
    quotaGuard = quotaGuard,
  )

  val multipartAssembler = MultipartSmsAssembler()
  val commandProcessor = CommandProcessorUseCase(
    userRepository = userRepository,
    inviteRepository = inviteRepository,
    smsMessageRepository = smsMessageRepository,
    smsQueueRepository = smsQueueRepository,
    auditLogRepository = auditLogRepository,
    configRepository = settingsRepository,
    internetEngine = internetEngine,
    telegramEngine = telegramEngine,
    quotaGuard = quotaGuard,
  )

  val directSmsTransport = DirectSmsTransport(context.applicationContext)

  val queueDispatcher: SmsQueueDispatcher by lazy {
    SmsQueueDispatcher(
      smsQueueRepository = smsQueueRepository,
      smsMessageRepository = smsMessageRepository,
      auditLogRepository = auditLogRepository,
      configRepository = settingsRepository,
      smsTransport = object : com.example.domain.repository.SmsTransport {
        override suspend fun sendSms(phoneE164: String, text: String) =
          smsGateway.sendSms(phoneE164, text)
      },
      quotaGuard = quotaGuard,
    )
  }

  val smsGateway: CompliantSmsGateway by lazy {
    CompliantSmsGateway(
      multipartAssembler = multipartAssembler,
      commandProcessor = commandProcessor,
      queueDispatcher = queueDispatcher,
      directSmsTransport = directSmsTransport,
    )
  }

  val backupManager = EncryptedBackupManager(
    context = context,
    database = database,
    settingsRepository = settingsRepository,
    cryptoManager = cryptoManager,
  )

  @Volatile
  var ipcToken: String = ""
    internal set

  private var ipcServer: LocalIpcHttpServer? = null

  suspend fun setOrGenerateIpcToken(customToken: String? = null): String {
    val updated = if (customToken == null) {
      settingsRepository.setIpcToken("")
    } else {
      settingsRepository.setIpcToken(customToken)
    }
    ipcToken = updated
    return updated
  }

  fun startRuntime() {
    // Ensure lazy graph initialized
    queueDispatcher
    smsGateway
    telegramEngine.startListeningUpdates(appScope)

    ServerRuntimeBridge.onTickQueue = {
      smsGateway.flushExpiredAndDispatch()
    }
    ServerRuntimeBridge.onRecoverAfterBoot = {
      auditLogRepository.log("SYSTEM", "BOOT_RECOVERY", "Recovered pending sms_queue after restart")
    }
    ServerRuntimeBridge.onIncomingSmsPdu = { part ->
      smsGateway.processInboundPart(part)
    }
    ServerRuntimeBridge.onDeliveryReceipt = { phone, delivered ->
      appScope.launch {
        auditLogRepository.log(
          actor = phone,
          actionType = if (delivered) "SMS_DELIVERED" else "SMS_DELIVERY_FAILED",
          details = if (delivered) "Оператор подтвердил доставку SMS" else "Сбой доставки SMS оператором",
        )
      }
    }

    appScope.launch {
      settingsRepository.ipcTokenFlow.collect { latestToken ->
        if (latestToken.isNotBlank()) {
          ipcToken = latestToken
        }
      }
    }

    appScope.launch {
      settingsRepository.ensureDefaultPinInitialized("1234")
      val token = settingsRepository.getOrCreateIpcToken()
      ipcToken = token
      val cfg = settingsRepository.getConfig()
      if (ipcServer == null) {
        ipcServer = LocalIpcHttpServer(
          port = cfg.ipcPort,
          authTokenProvider = { ipcToken },
          sessionRootDir = tdClientGateway.rootSessionsDirectory().absolutePath,
          userRepository = userRepository,
          smsMessageRepository = smsMessageRepository,
          smsQueueRepository = smsQueueRepository,
          telegramRepository = telegramRepository,
          tdClientGateway = tdClientGateway,
          configRepository = settingsRepository,
          telegramEngine = telegramEngine,
          onCommandReceived = { req -> smsGateway.processDirectCommand(req) },
        ).also { it.start(appScope) }
      }
    }
  }
}

class SmsBrowserApplication : Application() {
  lateinit var container: ServerContainer
    private set

  override fun onCreate() {
    super.onCreate()
    container = ServerContainer(this)
    container.startRuntime()
    runCatching { ServerForegroundService.start(this) }
  }
}
