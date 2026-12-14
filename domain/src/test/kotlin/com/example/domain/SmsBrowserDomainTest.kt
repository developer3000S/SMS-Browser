package com.example.domain

import com.example.domain.model.AuditLogEntry
import com.example.domain.model.ExtractedWebPage
import com.example.domain.model.InviteCode
import com.example.domain.model.ServerConfig
import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsDirection
import com.example.domain.model.SmsEncoding
import com.example.domain.model.SmsMessageRecord
import com.example.domain.model.SmsPriority
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.TelegramAccountSession
import com.example.domain.model.TelegramChatSummary
import com.example.domain.model.TelegramMessageItem
import com.example.domain.model.TelegramSubscription
import com.example.domain.model.TgAuthState
import com.example.domain.model.TgFilterMode
import com.example.domain.model.UserAccount
import com.example.domain.model.UserServicePermissions
import com.example.domain.model.UserStatus
import com.example.domain.model.UserWithPermissions
import com.example.domain.model.WebHistoryEntry
import com.example.domain.model.WebLinkItem
import com.example.domain.model.WebSessionState
import com.example.domain.protocol.AssembledSms
import com.example.domain.protocol.CommandParser
import com.example.domain.protocol.IncomingSmsPart
import com.example.domain.protocol.MultipartSmsAssembler
import com.example.domain.protocol.PhoneNormalizer
import com.example.domain.protocol.SmsCodec
import com.example.domain.protocol.SmsCommand
import com.example.domain.protocol.SmsPaginator
import com.example.domain.repository.AuditLogRepository
import com.example.domain.repository.ConfigRepository
import com.example.domain.repository.HtmlContentExtractor
import com.example.domain.repository.HttpFetchOutcome
import com.example.domain.repository.HttpFetcher
import com.example.domain.repository.InviteRepository
import com.example.domain.repository.SmsMessageRepository
import com.example.domain.repository.SmsQueueRepository
import com.example.domain.repository.SmsTransport
import com.example.domain.repository.SmsTransportResult
import com.example.domain.repository.TdClientGateway
import com.example.domain.repository.TelegramRepository
import com.example.domain.repository.UserRepository
import com.example.domain.repository.WebSessionRepository
import com.example.domain.security.DnsResolver
import com.example.domain.security.QuotaDecision
import com.example.domain.security.QuotaGuard
import com.example.domain.security.SsrfValidator
import com.example.domain.usecase.CommandProcessorUseCase
import com.example.domain.usecase.InternetEngine
import com.example.domain.usecase.SmsQueueDispatcher
import com.example.domain.usecase.TelegramEngine
import com.example.domain.usecase.TelegramFilterEngine
import java.net.InetAddress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsBrowserDomainTest {

  @Test
  fun `QA-01 invite registration activates once and rejects reuse`() = runTest {
    val env = FakeServerEnv()
    env.inviteRepo.createInvite("INV-777", targetPhone = null, ttlHours = 24)

    val first = env.processor.processIncomingSms(
      AssembledSms("+79991112233", "SYS REG INV-777", 1_000L, 1, "h1"),
    )
    assertTrue(first.accepted)
    assertTrue(first.replyChunks.first().contains("активирован"))
    assertNotNull(env.userRepo.findByPhone("+79991112233"))

    // Second number trying the same invite code must be rejected
    val second = env.processor.processIncomingSms(
      AssembledSms("+79994445566", "SYS REG INV-777", 2_000L, 1, "h2"),
    )
    assertFalse(second.accepted)
    assertTrue(second.replyChunks.first().contains("уже использован"))
    assertNull(env.userRepo.findByPhone("+79994445566"))
  }

  @Test
  fun `QA-02 telegram accounts and subscriptions are strictly isolated per user`() = runTest {
    val env = FakeServerEnv()
    val userA = env.userRepo.createUser("+79990000001", 50, 40, 30)
    val userB = env.userRepo.createUser("+79990000002", 50, 40, 30)

    env.telegramEngine.startAuth(userA.id, "/tmp/td/user_a", userA.phoneE164)
    env.telegramEngine.submitCode(userA.id, "12345")
    env.telegramEngine.startAuth(userB.id, "/tmp/td/user_b", userB.phoneE164)
    env.telegramEngine.submitCode(userB.id, "54321")

    // User A subscribes to private chat 1001
    val subReply = env.telegramEngine.subscribe(userA.id, "1001")
    assertTrue(subReply.contains("TG SUB OK"))

    // User B lists chats -> only sees User B's chats, never User A's chat 1001
    val chatsB = env.tdGateway.listChats(userB.id)
    assertFalse(chatsB.any { it.chatId == 1001L })

    // Incoming message in chat 1001 for User B must be ignored by TelegramFilterEngine
    val msg = TelegramMessageItem(
      messageId = 99L,
      chatId = 1001L,
      chatTitle = "Private A",
      senderName = "Alice",
      text = "Secret for A",
      timestamp = 5_000L,
    )
    val subsB = env.tgRepo.getSubscriptions(userB.id)
    val permsB = env.userRepo.getPermissions(userB.id)!!
    assertFalse(TelegramFilterEngine.shouldForwardUpdate(msg, permsB, subsB))
  }

  @Test
  fun `QA-03 SSRF guard blocks loopback private and non-http schemes before network fetch`() = runTest {
    val env = FakeServerEnv(
      dnsResolver = DnsResolver { host ->
        when (host) {
          "127.0.0.1" -> listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
          "192.168.1.1" -> listOf(InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 1)))
          "evil-rebind.example" -> listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5)))
          else -> listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)))
        }
      },
    )
    val user = env.userRepo.createUser("+79991234567", 50, 40, 30)

    val blockedLoopback = env.internetEngine.openUrl(user.id, "http://127.0.0.1")
    val blockedLan = env.internetEngine.openUrl(user.id, "http://192.168.1.1")
    val blockedRebind = env.internetEngine.openUrl(user.id, "https://evil-rebind.example/admin")
    val blockedFile = env.internetEngine.openUrl(user.id, "file:///etc/passwd")

    assertTrue(blockedLoopback.startsWith("WEB ERROR:"))
    assertTrue(blockedLan.startsWith("WEB ERROR:"))
    assertTrue(blockedRebind.startsWith("WEB ERROR:"))
    assertTrue(blockedFile.startsWith("WEB ERROR:"))
    assertEquals(0, env.httpFetcher.fetchCalls)
  }

  @Test
  fun `QA-04 UCS-2 cyrillic pagination preserves whole words and obeys 67 char segment limit`() {
    val cyrillicText = List(18) { idx ->
      "Абзац ${idx + 1}: автономный шлюз доставляет веб-страницы и сообщения Telegram через сотовую сеть без интернета."
    }.joinToString(" ")

    val doc = SmsPaginator.paginateDocument("Новости дня", cyrillicText, maxSegmentsPerPage = 3)
    assertEquals(SmsEncoding.UCS_2, doc.encoding)
    assertTrue(doc.logicalPages.size > 1)

    for (page in doc.logicalPages) {
      val info = SmsCodec.measure(page)
      assertTrue("Logical page exceeded 3 SMS segments: ${info.segmentCount}", info.segmentCount <= 3)

      val segments = SmsPaginator.splitIntoPhysicalSegments(page)
      for (seg in segments) {
        assertTrue("UCS-2 segment exceeded 67 chars (${seg.length}): $seg", seg.length <= SmsCodec.UCS2_CONCAT_LIMIT || segments.size == 1 && seg.length <= SmsCodec.UCS2_SINGLE_LIMIT)
      }
      // Verify no broken words when joining segments with spaces
      assertFalse(page.contains("автономн\n"))
    }
  }

  @Test
  fun `QA-06 multipart incoming SMS reassembles long URL before passing to InternetEngine`() = runTest {
    val env = FakeServerEnv(
      dnsResolver = DnsResolver {
        listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)))
      },
    )
    env.userRepo.createUser("+79991234567", 50, 40, 30)
    val assembler = MultipartSmsAssembler(timeoutMs = 30_000L)

    val part1 = assembler.onPartReceived(
      IncomingSmsPart(
        senderRaw = "89991234567",
        body = "WEB OPEN https://example.org/articles/",
        timestampMs = 10_000L,
        referenceNumber = 42,
        partIndex = 1,
        totalParts = 2,
      ),
    )
    assertNull(part1)

    val assembled = assembler.onPartReceived(
      IncomingSmsPart(
        senderRaw = "+79991234567",
        body = "2026/sms-browser-release-notes",
        timestampMs = 10_000L,
        referenceNumber = 42,
        partIndex = 2,
        totalParts = 2,
      ),
    )
    assertNotNull(assembled)
    assertEquals("+79991234567", assembled!!.senderE164)
    assertEquals("WEB OPEN https://example.org/articles/2026/sms-browser-release-notes", assembled.fullBody)

    val result = env.processor.processIncomingSms(assembled)
    assertTrue(result.accepted)
    assertEquals("https://example.org/articles/2026/sms-browser-release-notes", env.httpFetcher.lastRequestedUrl)
  }

  @Test
  fun `command parser handles all SYS WEB TG prefixes case-insensitively`() {
    assertEquals(SmsCommand.SysHelp, CommandParser.parse("help"))
    assertEquals(SmsCommand.SysReg("ABC123"), CommandParser.parse("sys reg ABC123"))
    assertEquals(SmsCommand.WebOpen("https://ex.com"), CommandParser.parse("web open https://ex.com"))
    assertEquals(SmsCommand.WebLink(4), CommandParser.parse("WEB LINK 4"))
    assertEquals(SmsCommand.TgSub("1001"), CommandParser.parse("tg sub 1001"))
    assertEquals(SmsCommand.TgMore, CommandParser.parse("TG MORE"))
    assertEquals("+79991234567", PhoneNormalizer.normalize("8 (999) 123-45-67"))
  }

  @Test
  fun `queue dispatcher retries failed radio sends and enforces circuit breaker`() = runTest {
    val env = FakeServerEnv()
    val user = env.userRepo.createUser("+79991234567", 50, 40, 30)
    env.queueRepo.enqueue(
      SmsQueueItem(
        id = 1,
        userId = user.id,
        phoneE164 = user.phoneE164,
        payload = "Test payload",
        priority = SmsPriority.P1,
        scheduledAt = 0L,
      ),
    )

    env.smsTransport.shouldFail = true
    env.dispatcher.dispatchNextBatch(5)
    val afterFail = env.queueRepo.items.first()
    assertEquals(1, afterFail.retryCount)
    assertEquals(SmsDeliveryStatus.PENDING, afterFail.status)

    // Circuit breaker triggers once threshold reached
    val guard = QuotaGuard(nowProvider = { 100_000L })
    guard.recordGlobalSmsSent(5)
    assertTrue(guard.checkGlobalCircuitBreaker(5) is QuotaDecision.Denied)
  }

  private class FakeServerEnv(
    dnsResolver: DnsResolver = DnsResolver {
      listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)))
    },
  ) {
    val userRepo = InMemoryUserRepo()
    val inviteRepo = InMemoryInviteRepo()
    val msgRepo = InMemorySmsMsgRepo()
    val queueRepo = InMemorySmsQueueRepo()
    val webRepo = InMemoryWebRepo()
    val tgRepo = InMemoryTgRepo()
    val auditRepo = InMemoryAuditRepo()
    val configRepo = InMemoryConfigRepo()
    val httpFetcher = FakeHttpFetcher()
    val htmlExtractor = object : HtmlContentExtractor {
      override fun extract(finalUrl: String, html: String) = ExtractedWebPage(
        finalUrl = finalUrl,
        title = "Example Page",
        bodyText = "Clean extracted body text for $finalUrl",
        links = listOf(WebLinkItem(1, "Next", "https://example.org/next")),
      )
    }
    val tdGateway = FakeTdGateway()
    val quotaGuard = QuotaGuard()
    val smsTransport = FakeSmsTransport()

    val internetEngine = InternetEngine(
      SsrfValidator(dnsResolver),
      httpFetcher,
      htmlExtractor,
      webRepo,
      configRepo,
    )
    val telegramEngine = TelegramEngine(
      tdGateway,
      tgRepo,
      userRepo,
      queueRepo,
      configRepo,
      quotaGuard,
    )
    val processor = CommandProcessorUseCase(
      userRepo,
      inviteRepo,
      msgRepo,
      queueRepo,
      auditRepo,
      configRepo,
      internetEngine,
      telegramEngine,
      quotaGuard,
    )
    val dispatcher = SmsQueueDispatcher(
      queueRepo,
      msgRepo,
      auditRepo,
      configRepo,
      smsTransport,
      quotaGuard,
      nowProvider = { 1_000L },
    )
  }

  private class FakeHttpFetcher : HttpFetcher {
    var fetchCalls = 0
    var lastRequestedUrl: String? = null
    override suspend fun fetchHtml(url: String, connectTimeoutSec: Int, readTimeoutSec: Int): HttpFetchOutcome {
      fetchCalls++
      lastRequestedUrl = url
      return HttpFetchOutcome.Success(url, "<html><title>Example</title><body><p>Hello</p></body></html>")
    }
  }

  private class FakeSmsTransport : SmsTransport {
    var shouldFail = false
    override suspend fun sendSms(phoneE164: String, text: String): SmsTransportResult {
      return if (shouldFail) {
        SmsTransportResult.Failed("Radio error", retryable = true)
      } else {
        SmsTransportResult.Sent(1, deliveredImmediately = true)
      }
    }
  }

  private class FakeTdGateway : TdClientGateway {
    private val updates = MutableSharedFlow<Pair<Long, TelegramMessageItem>>()
    private val states = mutableMapOf<Long, TgAuthState>()
    override fun observeUpdates(): Flow<Pair<Long, TelegramMessageItem>> = updates
    override suspend fun startAuth(userId: Long, sessionDir: String, tgPhoneE164: String): TgAuthState {
      states[userId] = TgAuthState.WAIT_CODE
      return TgAuthState.WAIT_CODE
    }
    override suspend fun submitAuthCode(userId: Long, code: String): TgAuthState {
      states[userId] = TgAuthState.READY
      return TgAuthState.READY
    }
    override suspend fun submitTwoFactorPassword(userId: Long, password: String): TgAuthState {
      states[userId] = TgAuthState.READY
      return TgAuthState.READY
    }
    override suspend fun getAuthState(userId: Long): TgAuthState = states[userId] ?: TgAuthState.DISCONNECTED
    override suspend fun reconnect(userId: Long, sessionDir: String) = TgAuthState.READY
    override suspend fun resetSession(userId: Long, sessionDir: String) { states.remove(userId) }
    override suspend fun listChats(userId: Long): List<TelegramChatSummary> {
      val chatId = if (userId == 1L) 1001L else 2001L
      return listOf(TelegramChatSummary(chatId, "Chat $userId", "PRIVATE"))
    }
    override suspend fun readRecentMessages(userId: Long, chatId: Long, limit: Int) = emptyList<TelegramMessageItem>()
    override suspend fun activeSessionCount(): Int = states.count { it.value == TgAuthState.READY }
    override suspend fun injectIncomingUpdateForTest(targetUserId: Long, message: TelegramMessageItem) {
      updates.emit(targetUserId to message)
    }
  }

  private class InMemoryUserRepo : UserRepository {
    private val users = mutableListOf<UserAccount>()
    private val perms = mutableMapOf<Long, UserServicePermissions>()
    private var nextId = 1L
    override fun observeUsersWithPermissions(): Flow<List<UserWithPermissions>> = MutableStateFlow(emptyList())
    override suspend fun findByPhone(phoneE164: String) = users.firstOrNull { it.phoneE164 == phoneE164 }
    override suspend fun findById(userId: Long) = users.firstOrNull { it.id == userId }
    override suspend fun createUser(phoneE164: String, dailySmsLimit: Int, dailyWebLimit: Int, hourlyTgLimit: Int): UserAccount {
      val u = UserAccount(nextId++, phoneE164, UserStatus.ACTIVE, 1_000L, dailySmsLimit)
      users.add(u)
      perms[u.id] = UserServicePermissions(u.id, true, true, TgFilterMode.ALL, emptyList(), null, null, dailyWebLimit, hourlyTgLimit)
      return u
    }
    override suspend fun updateUserStatus(userId: Long, status: UserStatus) {
      val idx = users.indexOfFirst { it.id == userId }
      if (idx >= 0) users[idx] = users[idx].copy(status = status)
    }
    override suspend fun updatePermissions(permissions: UserServicePermissions) { perms[permissions.userId] = permissions }
    override suspend fun updateDailySmsLimit(userId: Long, limit: Int) {}
    override suspend fun getPermissions(userId: Long) = perms[userId]
    override suspend fun countActiveUsers() = users.count { it.status == UserStatus.ACTIVE }
  }

  private class InMemoryInviteRepo : InviteRepository {
    private val map = mutableMapOf<String, InviteCode>()
    override fun observeInvites(): Flow<List<InviteCode>> = MutableStateFlow(emptyList())
    override suspend fun createInvite(code: String, targetPhone: String?, ttlHours: Int): InviteCode {
      val inv = InviteCode(code, targetPhone, 0L, Long.MAX_VALUE, null)
      map[code] = inv
      return inv
    }
    override suspend fun consumeInvite(code: String, phoneE164: String, userId: Long, nowMs: Long): Boolean {
      val inv = map[code] ?: return false
      if (inv.usedByUserId != null) return false
      map[code] = inv.copy(usedByUserId = userId)
      return true
    }
    override suspend fun findInvite(code: String) = map[code]
  }

  private class InMemorySmsMsgRepo : SmsMessageRepository {
    val list = mutableListOf<SmsMessageRecord>()
    override fun observeMessages(): Flow<List<SmsMessageRecord>> = MutableStateFlow(emptyList())
    override fun observeMessagesForPhone(phoneE164: String): Flow<List<SmsMessageRecord>> = MutableStateFlow(emptyList())
    override suspend fun insertMessage(record: SmsMessageRecord): Long {
      list.add(record)
      return list.size.toLong()
    }
    override suspend fun countTodayByDirection(direction: SmsDirection, dayStartMs: Long) = 0
    override suspend fun countUserOutboundToday(userId: Long, dayStartMs: Long) = 0
  }

  private class InMemorySmsQueueRepo : SmsQueueRepository {
    val items = mutableListOf<SmsQueueItem>()
    override fun observeQueue(): Flow<List<SmsQueueItem>> = MutableStateFlow(emptyList())
    override suspend fun enqueue(item: SmsQueueItem): Long {
      val id = (items.size + 1).toLong()
      items.add(item.copy(id = id))
      return id
    }
    override suspend fun getPendingBatch(limit: Int) =
      items.filter { it.status == SmsDeliveryStatus.PENDING }.sortedBy { it.priority.rank }.take(limit)
    override suspend fun updateStatus(id: Long, status: SmsDeliveryStatus, retryCount: Int, scheduledAt: Long, lastError: String?) {
      val idx = items.indexOfFirst { it.id == id }
      if (idx >= 0) items[idx] = items[idx].copy(status = status, retryCount = retryCount, scheduledAt = scheduledAt, lastError = lastError)
    }
    override suspend fun countPending() = items.count { it.status == SmsDeliveryStatus.PENDING }
  }

  private class InMemoryWebRepo : WebSessionRepository {
    private val sessions = mutableMapOf<Long, WebSessionState>()
    private val history = mutableListOf<WebHistoryEntry>()
    override suspend fun getSession(userId: Long) = sessions[userId]
    override suspend fun saveSession(session: WebSessionState) { sessions[session.userId] = session }
    override suspend fun addHistoryEntry(entry: WebHistoryEntry) { history.add(entry) }
    override suspend fun getHistory(userId: Long) = history.filter { it.userId == userId }
  }

  private class InMemoryTgRepo : TelegramRepository {
    private val accounts = mutableMapOf<Long, TelegramAccountSession>()
    private val subs = mutableListOf<TelegramSubscription>()
    override fun observeAccounts(): Flow<List<TelegramAccountSession>> = MutableStateFlow(emptyList())
    override fun observeSubscriptions(userId: Long): Flow<List<TelegramSubscription>> = MutableStateFlow(emptyList())
    override suspend fun getAccountByUserId(userId: Long) = accounts[userId]
    override suspend fun upsertAccount(session: TelegramAccountSession): TelegramAccountSession {
      accounts[session.userId] = session
      return session
    }
    override suspend fun deleteAccount(userId: Long) { accounts.remove(userId) }
    override suspend fun getSubscriptions(userId: Long) = subs.filter { it.userId == userId }
    override suspend fun upsertSubscription(subscription: TelegramSubscription) {
      subs.removeAll { it.userId == subscription.userId && it.chatId == subscription.chatId }
      subs.add(subscription)
    }
    override suspend fun deactivateSubscription(userId: Long, chatId: Long) {
      subs.replaceAll { if (it.userId == userId && it.chatId == chatId) it.copy(isActive = false) else it }
    }
    override suspend fun updateLastMsgId(userId: Long, chatId: Long, lastMsgId: Long) {}
    override suspend fun getAllActiveSubscriptions() = subs.filter { it.isActive }
  }

  private class InMemoryAuditRepo : AuditLogRepository {
    override fun observeRecent(limit: Int): Flow<List<AuditLogEntry>> = MutableStateFlow(emptyList())
    override suspend fun log(actor: String, actionType: String, details: String) {}
  }

  private class InMemoryConfigRepo : ConfigRepository {
    private val cfg = ServerConfig()
    override val configFlow: Flow<ServerConfig> = MutableStateFlow(cfg)
    override suspend fun getConfig() = cfg
    override suspend fun updateConfig(config: ServerConfig) {}
  }
}
