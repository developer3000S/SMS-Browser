package com.example.domain.model

import kotlinx.serialization.Serializable

enum class UserStatus {
  ACTIVE,
  BLOCKED,
}

enum class TgFilterMode {
  ALL,
  MENTIONS_AND_REPLIES,
  KEYWORDS,
}

enum class TgAuthState {
  DISCONNECTED,
  WAIT_PHONE,
  WAIT_CODE,
  WAIT_PASSWORD_2FA,
  READY,
  ERROR,
}

enum class TelegramChatType {
  PRIVATE,
  GROUP,
  CHANNEL,
}

enum class SmsDirection {
  IN,
  OUT,
}

enum class SmsDeliveryStatus {
  PENDING,
  SENT,
  DELIVERED,
  FAILED,
}

enum class SmsPriority(val rank: Int) {
  P1(1), // System alerts and errors
  P2(2), // Direct replies to WEB/TG commands
  P3(3), // Telegram subscription push notifications
  P4(4), // Multi-page continuation content
}

enum class SmsEncoding {
  GSM_7,
  UCS_2,
}

data class UserAccount(
  val id: Long = 0,
  val phoneE164: String,
  val status: UserStatus = UserStatus.ACTIVE,
  val createdAt: Long,
  val dailySmsLimit: Int = 50,
)

data class InviteCode(
  val code: String,
  val targetPhone: String? = null,
  val createdAt: Long,
  val expiresAt: Long,
  val usedByUserId: Long? = null,
)

data class UserServicePermissions(
  val userId: Long,
  val webEnabled: Boolean = true,
  val tgEnabled: Boolean = true,
  val tgFilterMode: TgFilterMode = TgFilterMode.ALL,
  val keywords: List<String> = emptyList(),
  val quietHoursStartHour: Int? = null,
  val quietHoursEndHour: Int? = null,
  val dailyWebLimit: Int = 40,
  val hourlyTgLimit: Int = 30,
)

data class TelegramAccountSession(
  val id: Long = 0,
  val userId: Long,
  val tgUserId: Long? = null,
  val phoneHint: String? = null,
  val username: String? = null,
  val sessionDir: String,
  val authState: TgAuthState = TgAuthState.DISCONNECTED,
  val lastError: String? = null,
)

@Serializable
data class TelegramChatSummary(
  val chatId: Long,
  val title: String,
  val type: String, // PRIVATE, GROUP, CHANNEL
  val unreadCount: Int = 0,
  val lastMessagePreview: String = "",
)

data class TelegramMessageItem(
  val messageId: Long,
  val chatId: Long,
  val chatTitle: String,
  val senderName: String,
  val text: String,
  val timestamp: Long,
  val isOutgoing: Boolean = false,
  val mentionsUser: Boolean = false,
  val isReplyToUser: Boolean = false,
)

@Serializable
data class TelegramSubscription(
  val id: Long = 0,
  val userId: Long,
  val chatId: Long,
  val chatTitle: String,
  val isActive: Boolean = true,
  val lastMsgId: Long = 0,
)

@Serializable
data class WebLinkItem(
  val index: Int,
  val label: String,
  val url: String,
)

data class WebSessionState(
  val userId: Long,
  val currentUrl: String = "",
  val pageTitle: String = "",
  val currentPage: Int = 1,
  val totalPages: Int = 1,
  val cachedPages: List<String> = emptyList(),
  val links: List<WebLinkItem> = emptyList(),
  val historyStack: List<WebHistoryEntry> = emptyList(),
  val historyCursor: Int = -1,
)

@Serializable
data class WebHistoryEntry(
  val id: Long = 0,
  val userId: Long,
  val url: String,
  val title: String,
  val visitedAt: Long,
)

data class ExtractedWebPage(
  val finalUrl: String,
  val title: String,
  val bodyText: String,
  val links: List<WebLinkItem>,
)

data class SmsMessageRecord(
  val id: Long = 0,
  val userId: Long? = null,
  val direction: SmsDirection,
  val phoneE164: String,
  val body: String,
  val segmentsCount: Int,
  val status: SmsDeliveryStatus,
  val timestamp: Long,
)

data class SmsQueueItem(
  val id: Long = 0,
  val userId: Long? = null,
  val phoneE164: String,
  val payload: String,
  val priority: SmsPriority,
  val retryCount: Int = 0,
  val status: SmsDeliveryStatus = SmsDeliveryStatus.PENDING,
  val scheduledAt: Long,
  val lastError: String? = null,
)

data class AuditLogEntry(
  val id: Long = 0,
  val actor: String,
  val actionType: String,
  val details: String,
  val createdAt: Long,
)

@Serializable
data class ServerConfig(
  val defaultDailySmsLimit: Int = 50,
  val defaultDailyWebLimit: Int = 40,
  val defaultHourlyTgLimit: Int = 30,
  val httpConnectTimeoutSec: Int = 10,
  val httpReadTimeoutSec: Int = 15,
  val maxLogicalPageSegments: Int = 3,
  val circuitBreakerMaxSmsPerMinute: Int = 25,
  val defaultHomeUrl: String = "https://example.org",
  val ipcPort: Int = 8765,
  val serverPhoneNumber: String = "+79000000001",
)

data class ServerHealthSnapshot(
  val isRunning: Boolean = false,
  val startedAt: Long = 0L,
  val isOnline: Boolean = true,
  val simStateLabel: String = "SIM Ready (Gateway Mode)",
  val signalBars: Int = 4,
  val inboundToday: Int = 0,
  val outboundToday: Int = 0,
  val pendingQueueCount: Int = 0,
  val webEngineReady: Boolean = true,
  val activeTdLibSessions: Int = 0,
  val circuitBreakerTripped: Boolean = false,
)

data class UserWithPermissions(
  val user: UserAccount,
  val permissions: UserServicePermissions,
  val outboundToday: Int = 0,
)
