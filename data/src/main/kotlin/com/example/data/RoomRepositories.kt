package com.example.data

import com.example.core.database.AuditLogDao
import com.example.core.database.AuditLogEntity
import com.example.core.database.InviteDao
import com.example.core.database.InviteEntity
import com.example.core.database.SmsMessageDao
import com.example.core.database.SmsMessageEntity
import com.example.core.database.SmsQueueDao
import com.example.core.database.SmsQueueEntity
import com.example.core.database.TelegramAccountDao
import com.example.core.database.TelegramAccountEntity
import com.example.core.database.TelegramSubscriptionDao
import com.example.core.database.TelegramSubscriptionEntity
import com.example.core.database.UserDao
import com.example.core.database.UserEntity
import com.example.core.database.UserServiceDao
import com.example.core.database.UserServiceEntity
import com.example.core.database.WebHistoryDao
import com.example.core.database.WebHistoryEntity
import com.example.core.database.WebSessionDao
import com.example.core.database.WebSessionEntity
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.InviteCode
import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsDirection
import com.example.domain.model.SmsMessageRecord
import com.example.domain.model.SmsPriority
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.TelegramAccountSession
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
import com.example.domain.repository.AuditLogRepository
import com.example.domain.repository.InviteRepository
import com.example.domain.repository.SmsMessageRepository
import com.example.domain.repository.SmsQueueRepository
import com.example.domain.repository.TelegramRepository
import com.example.domain.repository.UserRepository
import com.example.domain.repository.WebSessionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val json = Json { ignoreUnknownKeys = true }

class RoomUserRepository(
  private val userDao: UserDao,
  private val userServiceDao: UserServiceDao,
  private val smsMessageDao: SmsMessageDao,
) : UserRepository {
  override fun observeUsersWithPermissions(): Flow<List<UserWithPermissions>> {
    return combine(
      userDao.observeAll(),
      userServiceDao.observeAll(),
      smsMessageDao.observeRecent(),
    ) { users, services, messages ->
      val serviceMap = services.associateBy { it.userId }
      val dayStart = System.currentTimeMillis() - (System.currentTimeMillis() % 86_400_000L)
      users.map { u ->
        val perms = serviceMap[u.id]?.toDomain() ?: UserServicePermissions(userId = u.id)
        val outToday = messages
          .filter { it.userId == u.id && it.direction == SmsDirection.OUT.name && it.timestamp >= dayStart }
          .sumOf { it.segmentsCount }
        UserWithPermissions(u.toDomain(), perms, outToday)
      }
    }
  }

  override suspend fun findByPhone(phoneE164: String): UserAccount? =
    userDao.findByPhone(phoneE164)?.toDomain()

  override suspend fun findById(userId: Long): UserAccount? =
    userDao.findById(userId)?.toDomain()

  override suspend fun createUser(
    phoneE164: String,
    dailySmsLimit: Int,
    dailyWebLimit: Int,
    hourlyTgLimit: Int,
  ): UserAccount {
    val now = System.currentTimeMillis()
    val entity = UserEntity(
      phoneE164 = phoneE164,
      status = UserStatus.ACTIVE.name,
      createdAt = now,
      dailySmsLimit = dailySmsLimit,
    )
    val id = userDao.insert(entity)
    userServiceDao.upsert(
      UserServiceEntity(
        userId = id,
        webEnabled = true,
        tgEnabled = true,
        tgFilterMode = TgFilterMode.ALL.name,
        keywordsJson = "[]",
        quietStartHour = null,
        quietEndHour = null,
        dailyWebLimit = dailyWebLimit,
        hourlyTgLimit = hourlyTgLimit,
      ),
    )
    return entity.copy(id = id).toDomain()
  }

  override suspend fun updateUserStatus(userId: Long, status: UserStatus) {
    userDao.updateStatus(userId, status.name)
  }

  override suspend fun updatePermissions(permissions: UserServicePermissions) {
    userServiceDao.upsert(permissions.toEntity())
  }

  override suspend fun updateDailySmsLimit(userId: Long, limit: Int) {
    userDao.updateDailySmsLimit(userId, limit.coerceIn(1, 1000))
  }

  override suspend fun getPermissions(userId: Long): UserServicePermissions? =
    userServiceDao.findByUserId(userId)?.toDomain()

  override suspend fun countActiveUsers(): Int = userDao.countActive()
}

class RoomInviteRepository(private val inviteDao: InviteDao) : InviteRepository {
  override fun observeInvites(): Flow<List<InviteCode>> =
    inviteDao.observeAll().map { list -> list.map { it.toDomain() } }

  override suspend fun createInvite(code: String, targetPhone: String?, ttlHours: Int): InviteCode {
    val now = System.currentTimeMillis()
    val entity = InviteEntity(
      code = code.trim().uppercase(),
      targetPhone = targetPhone?.takeIf { it.isNotBlank() },
      createdAt = now,
      expiresAt = now + ttlHours * 3_600_000L,
      usedByUserId = null,
    )
    inviteDao.upsert(entity)
    return entity.toDomain()
  }

  override suspend fun consumeInvite(code: String, phoneE164: String, userId: Long, nowMs: Long): Boolean {
    return inviteDao.consumeIfUnused(code.trim().uppercase(), userId, nowMs) > 0
  }

  override suspend fun findInvite(code: String): InviteCode? =
    inviteDao.findByCode(code.trim().uppercase())?.toDomain()
}

class RoomSmsMessageRepository(private val dao: SmsMessageDao) : SmsMessageRepository {
  override fun observeMessages(): Flow<List<SmsMessageRecord>> =
    dao.observeRecent().map { list -> list.map { it.toDomain() } }

  override fun observeMessagesForPhone(phoneE164: String): Flow<List<SmsMessageRecord>> =
    dao.observeForPhone(phoneE164).map { list -> list.map { it.toDomain() } }

  override suspend fun insertMessage(record: SmsMessageRecord): Long =
    dao.insert(record.toEntity())

  override suspend fun countTodayByDirection(direction: SmsDirection, dayStartMs: Long): Int =
    dao.countTodayByDirection(direction.name, dayStartMs)

  override suspend fun countUserOutboundToday(userId: Long, dayStartMs: Long): Int =
    dao.countUserOutboundToday(userId, dayStartMs)
}

class RoomSmsQueueRepository(private val dao: SmsQueueDao) : SmsQueueRepository {
  override fun observeQueue(): Flow<List<SmsQueueItem>> =
    dao.observeAll().map { list -> list.map { it.toDomain() } }

  override suspend fun enqueue(item: SmsQueueItem): Long =
    dao.insert(item.toEntity())

  override suspend fun getPendingBatch(limit: Int): List<SmsQueueItem> =
    dao.getPendingBatch(limit).map { it.toDomain() }

  override suspend fun updateStatus(
    id: Long,
    status: SmsDeliveryStatus,
    retryCount: Int,
    scheduledAt: Long,
    lastError: String?,
  ) {
    dao.updateStatus(id, status.name, retryCount, scheduledAt, lastError)
  }

  override suspend fun countPending(): Int = dao.countPending()
}

class RoomWebSessionRepository(
  private val sessionDao: WebSessionDao,
  private val historyDao: WebHistoryDao,
) : WebSessionRepository {
  override suspend fun getSession(userId: Long): WebSessionState? {
    val entity = sessionDao.findByUserId(userId) ?: return null
    val history = historyDao.getForUser(userId).map { it.toDomain() }
    val pages = runCatching { json.decodeFromString<List<String>>(entity.cachedPagesJson) }.getOrDefault(emptyList())
    val links = runCatching { json.decodeFromString<List<WebLinkItem>>(entity.linksJson) }.getOrDefault(emptyList())
    return WebSessionState(
      userId = entity.userId,
      currentUrl = entity.currentUrl,
      pageTitle = entity.pageTitle,
      currentPage = entity.currentPage,
      totalPages = entity.totalPages,
      cachedPages = pages,
      links = links,
      historyStack = history,
      historyCursor = entity.historyCursor,
    )
  }

  override suspend fun saveSession(session: WebSessionState) {
    sessionDao.upsert(
      WebSessionEntity(
        userId = session.userId,
        currentUrl = session.currentUrl,
        pageTitle = session.pageTitle,
        currentPage = session.currentPage,
        totalPages = session.totalPages,
        cachedPagesJson = json.encodeToString(session.cachedPages),
        linksJson = json.encodeToString(session.links),
        historyCursor = session.historyCursor,
      ),
    )
  }

  override suspend fun addHistoryEntry(entry: WebHistoryEntry) {
    historyDao.insert(
      WebHistoryEntity(
        id = entry.id,
        userId = entry.userId,
        url = entry.url,
        title = entry.title,
        visitedAt = entry.visitedAt,
      ),
    )
  }

  override suspend fun getHistory(userId: Long): List<WebHistoryEntry> =
    historyDao.getForUser(userId).map { it.toDomain() }
}

class RoomTelegramRepository(
  private val accountDao: TelegramAccountDao,
  private val subscriptionDao: TelegramSubscriptionDao,
) : TelegramRepository {
  override fun observeAccounts(): Flow<List<TelegramAccountSession>> =
    accountDao.observeAll().map { list -> list.map { it.toDomain() } }

  override fun observeSubscriptions(userId: Long): Flow<List<TelegramSubscription>> =
    subscriptionDao.observeForUser(userId).map { list -> list.map { it.toDomain() } }

  override suspend fun getAccountByUserId(userId: Long): TelegramAccountSession? =
    accountDao.findByUserId(userId)?.toDomain()

  override suspend fun upsertAccount(session: TelegramAccountSession): TelegramAccountSession {
    val existing = accountDao.findByUserId(session.userId)
    val entity = session.copy(id = existing?.id ?: session.id).toEntity()
    val id = accountDao.upsert(entity)
    return session.copy(id = if (id > 0) id else entity.id)
  }

  override suspend fun deleteAccount(userId: Long) {
    accountDao.deleteByUserId(userId)
  }

  override suspend fun getSubscriptions(userId: Long): List<TelegramSubscription> =
    subscriptionDao.getForUser(userId).map { it.toDomain() }

  override suspend fun upsertSubscription(subscription: TelegramSubscription) {
    subscriptionDao.upsert(subscription.toEntity())
  }

  override suspend fun deactivateSubscription(userId: Long, chatId: Long) {
    subscriptionDao.deactivate(userId, chatId)
  }

  override suspend fun updateLastMsgId(userId: Long, chatId: Long, lastMsgId: Long) {
    subscriptionDao.updateLastMsgId(userId, chatId, lastMsgId)
  }

  override suspend fun getAllActiveSubscriptions(): List<TelegramSubscription> =
    subscriptionDao.getAllActive().map { it.toDomain() }
}

class RoomAuditLogRepository(private val dao: AuditLogDao) : AuditLogRepository {
  override fun observeRecent(limit: Int): Flow<List<AuditLogEntry>> =
    dao.observeRecent(limit).map { list -> list.map { it.toDomain() } }

  override suspend fun log(actor: String, actionType: String, details: String) {
    dao.insert(
      AuditLogEntity(
        actor = actor,
        actionType = actionType,
        details = details,
        createdAt = System.currentTimeMillis(),
      ),
    )
  }
}

private fun UserEntity.toDomain() = UserAccount(
  id = id,
  phoneE164 = phoneE164,
  status = runCatching { UserStatus.valueOf(status) }.getOrDefault(UserStatus.ACTIVE),
  createdAt = createdAt,
  dailySmsLimit = dailySmsLimit,
)

private fun InviteEntity.toDomain() = InviteCode(
  code = code,
  targetPhone = targetPhone,
  createdAt = createdAt,
  expiresAt = expiresAt,
  usedByUserId = usedByUserId,
)

private fun UserServiceEntity.toDomain() = UserServicePermissions(
  userId = userId,
  webEnabled = webEnabled,
  tgEnabled = tgEnabled,
  tgFilterMode = runCatching { TgFilterMode.valueOf(tgFilterMode) }.getOrDefault(TgFilterMode.ALL),
  keywords = runCatching { json.decodeFromString<List<String>>(keywordsJson) }.getOrDefault(emptyList()),
  quietHoursStartHour = quietStartHour,
  quietHoursEndHour = quietEndHour,
  dailyWebLimit = dailyWebLimit,
  hourlyTgLimit = hourlyTgLimit,
)

private fun UserServicePermissions.toEntity() = UserServiceEntity(
  userId = userId,
  webEnabled = webEnabled,
  tgEnabled = tgEnabled,
  tgFilterMode = tgFilterMode.name,
  keywordsJson = json.encodeToString(keywords),
  quietStartHour = quietHoursStartHour,
  quietEndHour = quietHoursEndHour,
  dailyWebLimit = dailyWebLimit,
  hourlyTgLimit = hourlyTgLimit,
)

private fun TelegramAccountEntity.toDomain() = TelegramAccountSession(
  id = id,
  userId = userId,
  tgUserId = tgUserId,
  phoneHint = phoneHint,
  username = username,
  sessionDir = sessionDir,
  authState = runCatching { TgAuthState.valueOf(authState) }.getOrDefault(TgAuthState.DISCONNECTED),
  lastError = lastError,
)

private fun TelegramAccountSession.toEntity() = TelegramAccountEntity(
  id = id,
  userId = userId,
  tgUserId = tgUserId,
  phoneHint = phoneHint,
  username = username,
  sessionDir = sessionDir,
  authState = authState.name,
  lastError = lastError,
)

private fun TelegramSubscriptionEntity.toDomain() = TelegramSubscription(
  id = id,
  userId = userId,
  chatId = chatId,
  chatTitle = chatTitle,
  isActive = isActive,
  lastMsgId = lastMsgId,
)

private fun TelegramSubscription.toEntity() = TelegramSubscriptionEntity(
  id = id,
  userId = userId,
  chatId = chatId,
  chatTitle = chatTitle,
  isActive = isActive,
  lastMsgId = lastMsgId,
)

private fun WebHistoryEntity.toDomain() = WebHistoryEntry(
  id = id,
  userId = userId,
  url = url,
  title = title,
  visitedAt = visitedAt,
)

private fun SmsMessageEntity.toDomain() = SmsMessageRecord(
  id = id,
  userId = userId,
  direction = runCatching { SmsDirection.valueOf(direction) }.getOrDefault(SmsDirection.IN),
  phoneE164 = phoneE164,
  body = body,
  segmentsCount = segmentsCount,
  status = runCatching { SmsDeliveryStatus.valueOf(status) }.getOrDefault(SmsDeliveryStatus.DELIVERED),
  timestamp = timestamp,
)

private fun SmsMessageRecord.toEntity() = SmsMessageEntity(
  id = id,
  userId = userId,
  direction = direction.name,
  phoneE164 = phoneE164,
  body = body,
  segmentsCount = segmentsCount,
  status = status.name,
  timestamp = timestamp,
)

private fun SmsQueueEntity.toDomain() = SmsQueueItem(
  id = id,
  userId = userId,
  phoneE164 = phoneE164,
  payload = payload,
  priority = SmsPriority.entries.firstOrNull { it.rank == priority } ?: SmsPriority.P2,
  retryCount = retryCount,
  status = runCatching { SmsDeliveryStatus.valueOf(status) }.getOrDefault(SmsDeliveryStatus.PENDING),
  scheduledAt = scheduledAt,
  lastError = lastError,
)

private fun SmsQueueItem.toEntity() = SmsQueueEntity(
  id = id,
  userId = userId,
  phoneE164 = phoneE164,
  payload = payload,
  priority = priority.rank,
  retryCount = retryCount,
  status = status.name,
  scheduledAt = scheduledAt,
  lastError = lastError,
)

private fun AuditLogEntity.toDomain() = AuditLogEntry(
  id = id,
  actor = actor,
  actionType = actionType,
  details = details,
  createdAt = createdAt,
)
