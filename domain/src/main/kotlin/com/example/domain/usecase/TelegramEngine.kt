package com.example.domain.usecase

import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsPriority
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.TelegramAccountSession
import com.example.domain.model.TelegramChatSummary
import com.example.domain.model.TelegramMessageItem
import com.example.domain.model.TelegramSubscription
import com.example.domain.model.TgAuthState
import com.example.domain.model.TgFilterMode
import com.example.domain.model.UserServicePermissions
import com.example.domain.model.UserStatus
import com.example.domain.protocol.SmsPaginator
import com.example.domain.repository.ConfigRepository
import com.example.domain.repository.SmsQueueRepository
import com.example.domain.repository.TdClientGateway
import com.example.domain.repository.TelegramRepository
import com.example.domain.repository.UserRepository
import com.example.domain.security.QuotaDecision
import com.example.domain.security.QuotaGuard
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

object TelegramFilterEngine {
  fun shouldForwardUpdate(
    message: TelegramMessageItem,
    permissions: UserServicePermissions,
    activeSubscriptions: List<TelegramSubscription>,
  ): Boolean {
    if (!permissions.tgEnabled) return false
    if (message.isOutgoing) return false
    if (message.text.isBlank()) return false

    val subscription = activeSubscriptions.firstOrNull {
      it.chatId == message.chatId && it.isActive
    } ?: return false

    if (message.messageId <= subscription.lastMsgId && subscription.lastMsgId > 0L) {
      return false
    }

    return when (permissions.tgFilterMode) {
      TgFilterMode.ALL -> true
      TgFilterMode.MENTIONS_AND_REPLIES -> message.mentionsUser || message.isReplyToUser
      TgFilterMode.KEYWORDS -> {
        if (permissions.keywords.isEmpty()) return false
        val lower = message.text.lowercase()
        permissions.keywords.any { kw -> kw.isNotBlank() && lower.contains(kw.trim().lowercase()) }
      }
    }
  }
}

class TelegramEngine(
  private val tdClientGateway: TdClientGateway,
  private val telegramRepository: TelegramRepository,
  private val userRepository: UserRepository,
  private val smsQueueRepository: SmsQueueRepository,
  private val configRepository: ConfigRepository,
  private val quotaGuard: QuotaGuard,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  // Per-user cached continuation chunks for TG MORE / TG SKIP
  private val pendingChunksByUser = ConcurrentHashMap<Long, MutableList<String>>()
  // Per-user ordered chat directory cache so TG READ/SUB <index> resolves cleanly
  private val chatIndexCache = ConcurrentHashMap<Long, List<TelegramChatSummary>>()

  private var updatesJob: Job? = null

  fun startListeningUpdates(scope: CoroutineScope) {
    if (updatesJob?.isActive == true) return
    updatesJob = scope.launch {
      tdClientGateway.observeUpdates().collect { (userId, message) ->
        handleIncomingUpdate(userId, message)
      }
    }
  }

  internal suspend fun handleIncomingUpdate(userId: Long, message: TelegramMessageItem) {
    val user = userRepository.findById(userId) ?: return
    if (user.status != UserStatus.ACTIVE) return
    val permissions = userRepository.getPermissions(userId) ?: return
    val subscriptions = telegramRepository.getSubscriptions(userId)

    if (!TelegramFilterEngine.shouldForwardUpdate(message, permissions, subscriptions)) {
      return
    }

    if (quotaGuard.consumeTgNotificationQuota(permissions) is QuotaDecision.Denied) {
      return
    }

    val config = configRepository.getConfig()
    val formatted = SmsPaginator.paginateDocument(
      title = "TG [${message.chatTitle}] ${message.senderName}:",
      body = message.text,
      maxSegmentsPerPage = config.maxLogicalPageSegments,
      footerHint = "TG MORE — далее | TG SKIP — пропустить",
    )

    val pages = formatted.logicalPages
    if (pages.size > 1) {
      pendingChunksByUser[userId] = pages.drop(1).toMutableList()
    } else {
      pendingChunksByUser.remove(userId)
    }

    val firstPage = pages.firstOrNull() ?: return
    telegramRepository.updateLastMsgId(userId, message.chatId, message.messageId)
    smsQueueRepository.enqueue(
      SmsQueueItem(
        userId = userId,
        phoneE164 = user.phoneE164,
        payload = firstPage,
        priority = SmsPriority.P3,
        status = SmsDeliveryStatus.PENDING,
        scheduledAt = nowProvider(),
      ),
    )
  }

  suspend fun status(userId: Long): String {
    val account = telegramRepository.getAccountByUserId(userId)
      ?: return "TG STATUS: Аккаунт не привязан. Выполните настройку через Admin UI или клиентское приложение."
    val subs = telegramRepository.getSubscriptions(userId).count { it.isActive }
    val state = tdClientGateway.getAuthState(userId)
    return "TG STATUS: ${state.name} | Подписок: $subs | Папка: ${account.sessionDir.substringAfterLast('/')}"
  }

  suspend fun listChats(userId: Long, filterType: String? = null): String {
    val account = telegramRepository.getAccountByUserId(userId)
    if (account == null || account.authState != TgAuthState.READY) {
      return "TG ERROR: Сессия Telegram не авторизована."
    }
    val allChats = tdClientGateway.listChats(userId)
    chatIndexCache[userId] = allChats
    val filtered = if (filterType == null) {
      allChats
    } else {
      allChats.filter { it.type.equals(filterType, ignoreCase = true) }
    }
    if (filtered.isEmpty()) {
      return "TG: Список диалогов пуст."
    }
    val subs = telegramRepository.getSubscriptions(userId).filter { it.isActive }.map { it.chatId }.toSet()
    val lines = filtered.take(12).mapIndexed { _, chat ->
      val idx = allChats.indexOfFirst { it.chatId == chat.chatId } + 1
      val mark = if (chat.chatId in subs) "[SUB]" else ""
      val unread = if (chat.unreadCount > 0) " (${chat.unreadCount})" else ""
      "$idx. ${chat.title.take(24)}$unread $mark"
    }
    return "TG Диалоги:\n${lines.joinToString("\n")}\nTG READ <N> | TG SUB <N>"
  }

  suspend fun readChat(userId: Long, chatIdOrIndex: String): String {
    val account = telegramRepository.getAccountByUserId(userId)
    if (account == null || account.authState != TgAuthState.READY) {
      return "TG ERROR: Сессия Telegram не авторизована."
    }
    val targetChat = resolveChat(userId, chatIdOrIndex)
      ?: return "TG ERROR: Чат '$chatIdOrIndex' не найден. Отправьте TG CHATS."
    val messages = tdClientGateway.readRecentMessages(userId, targetChat.chatId, limit = 5)
    if (messages.isEmpty()) {
      return "TG [${targetChat.title}]: Нет текстовых сообщений."
    }
    val combined = messages.joinToString("\n") { "${it.senderName}: ${it.text}" }
    val config = configRepository.getConfig()
    val paginated = SmsPaginator.paginateDocument(
      title = "TG [${targetChat.title}]",
      body = combined,
      maxSegmentsPerPage = config.maxLogicalPageSegments,
      footerHint = "TG MORE — далее | TG SKIP — пропустить",
    )
    if (paginated.logicalPages.size > 1) {
      pendingChunksByUser[userId] = paginated.logicalPages.drop(1).toMutableList()
    } else {
      pendingChunksByUser.remove(userId)
    }
    return paginated.logicalPages.first()
  }

  suspend fun subscribe(userId: Long, chatIdOrIndex: String): String {
    val account = telegramRepository.getAccountByUserId(userId)
    if (account == null || account.authState != TgAuthState.READY) {
      return "TG ERROR: Сессия Telegram не авторизована."
    }
    val targetChat = resolveChat(userId, chatIdOrIndex)
      ?: return "TG ERROR: Чат '$chatIdOrIndex' не найден."
    telegramRepository.upsertSubscription(
      TelegramSubscription(
        userId = userId,
        chatId = targetChat.chatId,
        chatTitle = targetChat.title,
        isActive = true,
        lastMsgId = 0L,
      ),
    )
    return "TG SUB OK: Подписка на «${targetChat.title}» включена."
  }

  suspend fun unsubscribe(userId: Long, chatIdOrIndex: String): String {
    val targetChat = resolveChat(userId, chatIdOrIndex)
    val chatId = targetChat?.chatId ?: chatIdOrIndex.toLongOrNull()
      ?: return "TG ERROR: Чат '$chatIdOrIndex' не найден."
    telegramRepository.deactivateSubscription(userId, chatId)
    return "TG UNSUB OK: Подписка на ${targetChat?.title ?: chatId} отключена."
  }

  fun more(userId: Long): String {
    val queue = pendingChunksByUser[userId]
    if (queue.isNullOrEmpty()) {
      return "TG MORE: Больше нет отложенных фрагментов."
    }
    val next = queue.removeAt(0)
    if (queue.isEmpty()) pendingChunksByUser.remove(userId)
    return next
  }

  fun skip(userId: Long): String {
    pendingChunksByUser.remove(userId)
    return "TG SKIP: Остаток сообщения пропущен."
  }

  suspend fun startAuth(userId: Long, baseSessionRootDir: String, tgPhone: String): TelegramAccountSession {
    val isolatedDir = "$baseSessionRootDir/user_$userId"
    val state = tdClientGateway.startAuth(userId, isolatedDir, tgPhone)
    return telegramRepository.upsertAccount(
      TelegramAccountSession(
        userId = userId,
        tgUserId = userId * 100_000L + 777L,
        phoneHint = tgPhone,
        sessionDir = isolatedDir,
        authState = state,
      ),
    )
  }

  suspend fun submitCode(userId: Long, code: String): TelegramAccountSession? {
    val existing = telegramRepository.getAccountByUserId(userId) ?: return null
    val state = tdClientGateway.submitAuthCode(userId, code)
    return telegramRepository.upsertAccount(
      existing.copy(
        authState = state,
        username = if (state == TgAuthState.READY) "tg_user_$userId" else existing.username,
      ),
    )
  }

  suspend fun submitPassword(userId: Long, password: String): TelegramAccountSession? {
    val existing = telegramRepository.getAccountByUserId(userId) ?: return null
    val state = tdClientGateway.submitTwoFactorPassword(userId, password)
    return telegramRepository.upsertAccount(
      existing.copy(
        authState = state,
        username = if (state == TgAuthState.READY) "tg_user_$userId" else existing.username,
      ),
    )
  }

  suspend fun reconnectSession(userId: Long): TelegramAccountSession? {
    val existing = telegramRepository.getAccountByUserId(userId) ?: return null
    val state = tdClientGateway.reconnect(userId, existing.sessionDir)
    return telegramRepository.upsertAccount(existing.copy(authState = state))
  }

  suspend fun resetSession(userId: Long) {
    val existing = telegramRepository.getAccountByUserId(userId) ?: return
    tdClientGateway.resetSession(userId, existing.sessionDir)
    telegramRepository.deleteAccount(userId)
  }

  private suspend fun resolveChat(userId: Long, idOrIndex: String): TelegramChatSummary? {
    val cached = chatIndexCache[userId] ?: tdClientGateway.listChats(userId).also {
      chatIndexCache[userId] = it
    }
    val num = idOrIndex.toLongOrNull() ?: return cached.firstOrNull {
      it.title.equals(idOrIndex, ignoreCase = true)
    }
    if (num in 1..cached.size.toLong()) {
      return cached[num.toInt() - 1]
    }
    return cached.firstOrNull { it.chatId == num }
  }
}
