package com.example.domain.repository

import com.example.domain.model.AuditLogEntry
import com.example.domain.model.ExtractedWebPage
import com.example.domain.model.InviteCode
import com.example.domain.model.ServerConfig
import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsMessageRecord
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.TelegramAccountSession
import com.example.domain.model.TelegramChatSummary
import com.example.domain.model.TelegramMessageItem
import com.example.domain.model.TelegramSubscription
import com.example.domain.model.TgAuthState
import com.example.domain.model.UserAccount
import com.example.domain.model.UserServicePermissions
import com.example.domain.model.UserStatus
import com.example.domain.model.UserWithPermissions
import com.example.domain.model.WebHistoryEntry
import com.example.domain.model.WebSessionState
import kotlinx.coroutines.flow.Flow

interface UserRepository {
  fun observeUsersWithPermissions(): Flow<List<UserWithPermissions>>
  suspend fun findByPhone(phoneE164: String): UserAccount?
  suspend fun findById(userId: Long): UserAccount?
  suspend fun createUser(
    phoneE164: String,
    dailySmsLimit: Int,
    dailyWebLimit: Int,
    hourlyTgLimit: Int,
  ): UserAccount
  suspend fun updateUserStatus(userId: Long, status: UserStatus)
  suspend fun updatePermissions(permissions: UserServicePermissions)
  suspend fun updateDailySmsLimit(userId: Long, limit: Int)
  suspend fun getPermissions(userId: Long): UserServicePermissions?
  suspend fun countActiveUsers(): Int
}

interface InviteRepository {
  fun observeInvites(): Flow<List<InviteCode>>
  suspend fun createInvite(code: String, targetPhone: String?, ttlHours: Int = 24): InviteCode
  suspend fun consumeInvite(code: String, phoneE164: String, userId: Long, nowMs: Long): Boolean
  suspend fun findInvite(code: String): InviteCode?
}

interface SmsMessageRepository {
  fun observeMessages(): Flow<List<SmsMessageRecord>>
  fun observeMessagesForPhone(phoneE164: String): Flow<List<SmsMessageRecord>>
  suspend fun insertMessage(record: SmsMessageRecord): Long
  suspend fun countTodayByDirection(direction: com.example.domain.model.SmsDirection, dayStartMs: Long): Int
  suspend fun countUserOutboundToday(userId: Long, dayStartMs: Long): Int
}

interface SmsQueueRepository {
  fun observeQueue(): Flow<List<SmsQueueItem>>
  suspend fun enqueue(item: SmsQueueItem): Long
  suspend fun getPendingBatch(limit: Int): List<SmsQueueItem>
  suspend fun updateStatus(
    id: Long,
    status: SmsDeliveryStatus,
    retryCount: Int,
    scheduledAt: Long,
    lastError: String? = null,
  )
  suspend fun countPending(): Int
}

interface WebSessionRepository {
  suspend fun getSession(userId: Long): WebSessionState?
  suspend fun saveSession(session: WebSessionState)
  suspend fun addHistoryEntry(entry: WebHistoryEntry)
  suspend fun getHistory(userId: Long): List<WebHistoryEntry>
}

interface TelegramRepository {
  fun observeAccounts(): Flow<List<TelegramAccountSession>>
  fun observeSubscriptions(userId: Long): Flow<List<TelegramSubscription>>
  suspend fun getAccountByUserId(userId: Long): TelegramAccountSession?
  suspend fun upsertAccount(session: TelegramAccountSession): TelegramAccountSession
  suspend fun deleteAccount(userId: Long)
  suspend fun getSubscriptions(userId: Long): List<TelegramSubscription>
  suspend fun upsertSubscription(subscription: TelegramSubscription)
  suspend fun deactivateSubscription(userId: Long, chatId: Long)
  suspend fun updateLastMsgId(userId: Long, chatId: Long, lastMsgId: Long)
  suspend fun getAllActiveSubscriptions(): List<TelegramSubscription>
}

interface AuditLogRepository {
  fun observeRecent(limit: Int = 100): Flow<List<AuditLogEntry>>
  suspend fun log(actor: String, actionType: String, details: String)
}

interface ConfigRepository {
  val configFlow: Flow<ServerConfig>
  suspend fun getConfig(): ServerConfig
  suspend fun updateConfig(config: ServerConfig)
}

interface HttpFetcher {
  suspend fun fetchHtml(url: String, connectTimeoutSec: Int, readTimeoutSec: Int): HttpFetchOutcome
}

sealed interface HttpFetchOutcome {
  data class Success(val finalUrl: String, val html: String) : HttpFetchOutcome
  data class Failure(val message: String) : HttpFetchOutcome
}

interface HtmlContentExtractor {
  fun extract(finalUrl: String, html: String): ExtractedWebPage
}

interface TdClientGateway {
  fun observeUpdates(): Flow<Pair<Long, TelegramMessageItem>>
  suspend fun startAuth(userId: Long, sessionDir: String, tgPhoneE164: String): TgAuthState
  suspend fun submitAuthCode(userId: Long, code: String): TgAuthState
  suspend fun submitTwoFactorPassword(userId: Long, password: String): TgAuthState
  suspend fun getAuthState(userId: Long): TgAuthState
  suspend fun reconnect(userId: Long, sessionDir: String): TgAuthState
  suspend fun resetSession(userId: Long, sessionDir: String)
  suspend fun listChats(userId: Long): List<TelegramChatSummary>
  suspend fun readRecentMessages(userId: Long, chatId: Long, limit: Int = 5): List<TelegramMessageItem>
  suspend fun activeSessionCount(): Int
  /**
   * Injects a simulated incoming Telegram update for isolated testing / QA-02 verification.
   */
  suspend fun injectIncomingUpdateForTest(targetUserId: Long, message: TelegramMessageItem)
}

interface SmsTransport {
  suspend fun sendSms(phoneE164: String, text: String): SmsTransportResult
}

sealed interface SmsTransportResult {
  data class Sent(val segmentsSent: Int, val deliveredImmediately: Boolean = false) : SmsTransportResult
  data class Failed(val errorMessage: String, val retryable: Boolean = true) : SmsTransportResult
}
