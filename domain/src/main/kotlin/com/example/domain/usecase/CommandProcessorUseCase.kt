package com.example.domain.usecase

import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsDirection
import com.example.domain.model.SmsMessageRecord
import com.example.domain.model.SmsPriority
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.UserAccount
import com.example.domain.model.UserStatus
import com.example.domain.protocol.AssembledSms
import com.example.domain.protocol.CommandParser
import com.example.domain.protocol.PhoneNormalizer
import com.example.domain.protocol.SmsCodec
import com.example.domain.protocol.SmsCommand
import com.example.domain.protocol.SmsPaginator
import com.example.domain.repository.AuditLogRepository
import com.example.domain.repository.ConfigRepository
import com.example.domain.repository.InviteRepository
import com.example.domain.repository.SmsMessageRepository
import com.example.domain.repository.SmsQueueRepository
import com.example.domain.repository.UserRepository
import com.example.domain.security.QuotaDecision
import com.example.domain.security.QuotaGuard

data class CommandExecutionResult(
  val replyChunks: List<String>,
  val priority: SmsPriority,
  val accepted: Boolean,
)

class CommandProcessorUseCase(
  private val userRepository: UserRepository,
  private val inviteRepository: InviteRepository,
  private val smsMessageRepository: SmsMessageRepository,
  private val smsQueueRepository: SmsQueueRepository,
  private val auditLogRepository: AuditLogRepository,
  private val configRepository: ConfigRepository,
  private val internetEngine: InternetEngine,
  private val telegramEngine: TelegramEngine,
  private val quotaGuard: QuotaGuard,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  suspend fun processIncomingSms(assembled: AssembledSms): CommandExecutionResult {
    val senderE164 = PhoneNormalizer.normalize(assembled.senderE164)
      ?: return CommandExecutionResult(emptyList(), SmsPriority.P1, accepted = false)

    val existingUser = userRepository.findByPhone(senderE164)
    smsMessageRepository.insertMessage(
      SmsMessageRecord(
        userId = existingUser?.id,
        direction = SmsDirection.IN,
        phoneE164 = senderE164,
        body = assembled.fullBody,
        segmentsCount = assembled.segmentsCount,
        status = SmsDeliveryStatus.DELIVERED,
        timestamp = assembled.timestampMs,
      ),
    )

    val command = CommandParser.parse(assembled.fullBody)
    val result = executeCommand(senderE164, existingUser, command)

    for (chunk in result.replyChunks) {
      smsQueueRepository.enqueue(
        SmsQueueItem(
          userId = existingUser?.id ?: userRepository.findByPhone(senderE164)?.id,
          phoneE164 = senderE164,
          payload = chunk,
          priority = result.priority,
          status = SmsDeliveryStatus.PENDING,
          scheduledAt = nowProvider(),
        ),
      )
    }
    return result
  }

  private suspend fun executeCommand(
    senderE164: String,
    user: UserAccount?,
    command: SmsCommand,
  ): CommandExecutionResult {
    if (command is SmsCommand.SysHelp) {
      return replySingle(HELP_TEXT, SmsPriority.P1)
    }

    if (command is SmsCommand.SysReg) {
      return handleRegistration(senderE164, user, command.inviteCode)
    }

    if (user == null) {
      auditLogRepository.log(senderE164, "UNAUTHORIZED_CMD", "Unregistered sender attempted command")
      return replySingle(
        "Доступ запрещён. Отправьте SYS REG <КОД> для активации.",
        SmsPriority.P1,
        accepted = false,
      )
    }

    if (user.status == UserStatus.BLOCKED) {
      auditLogRepository.log(senderE164, "BLOCKED_CMD", "Blocked user attempted command")
      return replySingle("Аккаунт заблокирован администратором.", SmsPriority.P1, accepted = false)
    }

    val config = configRepository.getConfig()
    if (quotaGuard.checkGlobalCircuitBreaker(config.circuitBreakerMaxSmsPerMinute) is QuotaDecision.Denied) {
      return replySingle("Сервер перегружен (Circuit Breaker). Повторите позже.", SmsPriority.P1, accepted = false)
    }

    val dayStart = startOfDayMs(nowProvider())
    val usedToday = smsMessageRepository.countUserOutboundToday(user.id, dayStart)
    if (quotaGuard.checkDailySmsQuota(user, usedToday) is QuotaDecision.Denied) {
      return replySingle("Суточный лимит SMS (${user.dailySmsLimit}) исчерпан.", SmsPriority.P1, accepted = false)
    }

    val permissions = userRepository.getPermissions(user.id)
      ?: return replySingle("Ошибка профиля прав доступа.", SmsPriority.P1, accepted = false)

    return when (command) {
      is SmsCommand.SysStatus -> {
        val tgState = telegramEngine.status(user.id)
        val remaining = (user.dailySmsLimit - usedToday).coerceAtLeast(0)
        val text = "STATUS: ACTIVE | Остаток SMS: $remaining/${user.dailySmsLimit} | WEB=${if (permissions.webEnabled) "ON" else "OFF"} | TG=${if (permissions.tgEnabled) "ON" else "OFF"}\n$tgState"
        replySingle(text, SmsPriority.P2)
      }
      is SmsCommand.WebOpen,
      is SmsCommand.WebNext,
      is SmsCommand.WebPrev,
      is SmsCommand.WebLinks,
      is SmsCommand.WebLink,
      is SmsCommand.WebBack,
      is SmsCommand.WebForward,
      is SmsCommand.WebRefresh,
      is SmsCommand.WebHome,
      is SmsCommand.WebStop -> {
        if (!permissions.webEnabled) {
          return replySingle("Доступ к модулю WEB отключён.", SmsPriority.P1, accepted = false)
        }
        if (command is SmsCommand.WebOpen || command is SmsCommand.WebLink || command is SmsCommand.WebHome || command is SmsCommand.WebRefresh) {
          val webQuota = quotaGuard.consumeWebQuota(permissions)
          if (webQuota is QuotaDecision.Denied) {
            return replySingle(webQuota.reason, SmsPriority.P1, accepted = false)
          }
        }
        val body = when (command) {
          is SmsCommand.WebOpen -> internetEngine.openUrl(user.id, command.url)
          is SmsCommand.WebNext -> internetEngine.nextPage(user.id)
          is SmsCommand.WebPrev -> internetEngine.prevPage(user.id)
          is SmsCommand.WebLinks -> internetEngine.listLinks(user.id)
          is SmsCommand.WebLink -> internetEngine.followLink(user.id, command.index)
          is SmsCommand.WebBack -> internetEngine.back(user.id)
          is SmsCommand.WebForward -> internetEngine.forward(user.id)
          is SmsCommand.WebRefresh -> internetEngine.refresh(user.id)
          is SmsCommand.WebHome -> internetEngine.home(user.id)
          is SmsCommand.WebStop -> internetEngine.stop(user.id)
        }
        val priority = if (command is SmsCommand.WebNext || command is SmsCommand.WebPrev) SmsPriority.P4 else SmsPriority.P2
        replyPaginated(body, priority)
      }
      is SmsCommand.TgStatus,
      is SmsCommand.TgChats,
      is SmsCommand.TgGroups,
      is SmsCommand.TgChannels,
      is SmsCommand.TgRead,
      is SmsCommand.TgSub,
      is SmsCommand.TgUnsub,
      is SmsCommand.TgMore,
      is SmsCommand.TgSkip -> {
        if (!permissions.tgEnabled) {
          return replySingle("Доступ к модулю TG отключён.", SmsPriority.P1, accepted = false)
        }
        val body = when (command) {
          is SmsCommand.TgStatus -> telegramEngine.status(user.id)
          is SmsCommand.TgChats -> telegramEngine.listChats(user.id, null)
          is SmsCommand.TgGroups -> telegramEngine.listChats(user.id, "GROUP")
          is SmsCommand.TgChannels -> telegramEngine.listChats(user.id, "CHANNEL")
          is SmsCommand.TgRead -> telegramEngine.readChat(user.id, command.chatIdOrIndex)
          is SmsCommand.TgSub -> telegramEngine.subscribe(user.id, command.chatIdOrIndex)
          is SmsCommand.TgUnsub -> telegramEngine.unsubscribe(user.id, command.chatIdOrIndex)
          is SmsCommand.TgMore -> telegramEngine.more(user.id)
          is SmsCommand.TgSkip -> telegramEngine.skip(user.id)
        }
        val priority = if (command is SmsCommand.TgMore) SmsPriority.P4 else SmsPriority.P2
        replyPaginated(body, priority)
      }
      is SmsCommand.Unknown -> {
        replySingle("Неизвестная команда. Отправьте HELP для списка команд.", SmsPriority.P1, accepted = false)
      }
    }
  }

  private suspend fun handleRegistration(
    senderE164: String,
    existingUser: UserAccount?,
    code: String,
  ): CommandExecutionResult {
    if (existingUser != null) {
      return replySingle("Номер $senderE164 уже зарегистрирован (${existingUser.status}).", SmsPriority.P1, accepted = false)
    }
    val invite = inviteRepository.findInvite(code.trim())
      ?: run {
        auditLogRepository.log(senderE164, "INVITE_REJECTED", "Unknown invite code: $code")
        return replySingle("Инвайт-код недействителен.", SmsPriority.P1, accepted = false)
      }

    val now = nowProvider()
    if (invite.usedByUserId != null) {
      auditLogRepository.log(senderE164, "INVITE_REUSE", "Attempted reuse of invite $code")
      return replySingle("Инвайт-код уже использован.", SmsPriority.P1, accepted = false)
    }
    if (now > invite.expiresAt) {
      return replySingle("Срок действия инвайт-кода истёк.", SmsPriority.P1, accepted = false)
    }
    if (!invite.targetPhone.isNullOrBlank() && invite.targetPhone != senderE164) {
      auditLogRepository.log(senderE164, "INVITE_PHONE_MISMATCH", "Invite $code bound to another phone")
      return replySingle("Инвайт-код привязан к другому номеру.", SmsPriority.P1, accepted = false)
    }

    val config = configRepository.getConfig()
    val created = userRepository.createUser(
      phoneE164 = senderE164,
      dailySmsLimit = config.defaultDailySmsLimit,
      dailyWebLimit = config.defaultDailyWebLimit,
      hourlyTgLimit = config.defaultHourlyTgLimit,
    )
    val consumed = inviteRepository.consumeInvite(invite.code, senderE164, created.id, now)
    if (!consumed) {
      return replySingle("Не удалось активировать инвайт-код.", SmsPriority.P1, accepted = false)
    }
    auditLogRepository.log(senderE164, "USER_ACTIVATED", "Activated via invite ${invite.code}")
    return replySingle(
      "SMS Browser: аккаунт $senderE164 активирован! Лимит: ${config.defaultDailySmsLimit} SMS/сут. Команды: WEB OPEN <URL>, TG STATUS, HELP.",
      SmsPriority.P1,
    )
  }

  private fun replySingle(text: String, priority: SmsPriority, accepted: Boolean = true): CommandExecutionResult {
    return CommandExecutionResult(listOf(text), priority, accepted)
  }

  private fun replyPaginated(text: String, priority: SmsPriority): CommandExecutionResult {
    val info = SmsCodec.measure(text)
    val chunks = if (info.segmentCount <= 6) {
      listOf(text)
    } else {
      SmsPaginator.splitIntoPhysicalSegments(text)
    }
    return CommandExecutionResult(chunks, priority, accepted = true)
  }

  private fun startOfDayMs(now: Long): Long = now - (now % 86_400_000L)

  companion object {
    const val HELP_TEXT =
      "SMS Browser v1.0:\nSYS REG <КОД>, SYS STATUS\nWEB OPEN <URL>, WEB NEXT/PREV, WEB LINKS, WEB LINK <N>, WEB BACK/FORWARD, WEB HOME/STOP\nTG STATUS, TG CHATS/GROUPS/CHANNELS, TG READ <ID>, TG SUB/UNSUB <ID>, TG MORE/SKIP"
  }
}
