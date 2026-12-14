package com.example.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "users",
  indices = [
    Index(value = ["phone_e164"], unique = true),
    Index(value = ["status"]),
    Index(value = ["created_at"]),
  ],
)
data class UserEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "phone_e164") val phoneE164: String,
  val status: String,
  @ColumnInfo(name = "created_at") val createdAt: Long,
  @ColumnInfo(name = "daily_sms_limit") val dailySmsLimit: Int,
)

@Entity(
  tableName = "invites",
  indices = [
    Index(value = ["created_at"]),
    Index(value = ["used_by_user_id"]),
  ],
)
data class InviteEntity(
  @PrimaryKey val code: String,
  @ColumnInfo(name = "target_phone") val targetPhone: String?,
  @ColumnInfo(name = "created_at") val createdAt: Long,
  @ColumnInfo(name = "expires_at") val expiresAt: Long,
  @ColumnInfo(name = "used_by_user_id") val usedByUserId: Long?,
)

@Entity(
  tableName = "user_services",
  foreignKeys = [
    ForeignKey(
      entity = UserEntity::class,
      parentColumns = ["id"],
      childColumns = ["user_id"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["user_id"], unique = true)],
)
data class UserServiceEntity(
  @PrimaryKey @ColumnInfo(name = "user_id") val userId: Long,
  @ColumnInfo(name = "web_enabled") val webEnabled: Boolean,
  @ColumnInfo(name = "tg_enabled") val tgEnabled: Boolean,
  @ColumnInfo(name = "tg_filter_mode") val tgFilterMode: String,
  @ColumnInfo(name = "keywords_json") val keywordsJson: String,
  @ColumnInfo(name = "quiet_start_hour") val quietStartHour: Int?,
  @ColumnInfo(name = "quiet_end_hour") val quietEndHour: Int?,
  @ColumnInfo(name = "daily_web_limit") val dailyWebLimit: Int,
  @ColumnInfo(name = "hourly_tg_limit") val hourlyTgLimit: Int,
)

@Entity(
  tableName = "telegram_accounts",
  foreignKeys = [
    ForeignKey(
      entity = UserEntity::class,
      parentColumns = ["id"],
      childColumns = ["user_id"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["user_id"], unique = true)],
)
data class TelegramAccountEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "user_id") val userId: Long,
  @ColumnInfo(name = "tg_user_id") val tgUserId: Long?,
  @ColumnInfo(name = "phone_hint") val phoneHint: String?,
  val username: String?,
  @ColumnInfo(name = "session_dir") val sessionDir: String,
  @ColumnInfo(name = "auth_state") val authState: String,
  @ColumnInfo(name = "last_error") val lastError: String?,
)

@Entity(
  tableName = "telegram_subscriptions",
  foreignKeys = [
    ForeignKey(
      entity = UserEntity::class,
      parentColumns = ["id"],
      childColumns = ["user_id"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [
    Index(value = ["user_id", "chat_id"], unique = true),
    Index(value = ["user_id"]),
  ],
)
data class TelegramSubscriptionEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "user_id") val userId: Long,
  @ColumnInfo(name = "chat_id") val chatId: Long,
  @ColumnInfo(name = "chat_title") val chatTitle: String,
  @ColumnInfo(name = "is_active") val isActive: Boolean,
  @ColumnInfo(name = "last_msg_id") val lastMsgId: Long,
)

@Entity(
  tableName = "web_sessions",
  foreignKeys = [
    ForeignKey(
      entity = UserEntity::class,
      parentColumns = ["id"],
      childColumns = ["user_id"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
)
data class WebSessionEntity(
  @PrimaryKey @ColumnInfo(name = "user_id") val userId: Long,
  @ColumnInfo(name = "current_url") val currentUrl: String,
  @ColumnInfo(name = "page_title") val pageTitle: String,
  @ColumnInfo(name = "current_page") val currentPage: Int,
  @ColumnInfo(name = "total_pages") val totalPages: Int,
  @ColumnInfo(name = "cached_pages_json") val cachedPagesJson: String,
  @ColumnInfo(name = "links_json") val linksJson: String,
  @ColumnInfo(name = "history_cursor") val historyCursor: Int,
)

@Entity(
  tableName = "web_history",
  foreignKeys = [
    ForeignKey(
      entity = UserEntity::class,
      parentColumns = ["id"],
      childColumns = ["user_id"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index(value = ["user_id"]), Index(value = ["visited_at"])],
)
data class WebHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "user_id") val userId: Long,
  val url: String,
  val title: String,
  @ColumnInfo(name = "visited_at") val visitedAt: Long,
)

@Entity(
  tableName = "sms_messages",
  indices = [
    Index(value = ["user_id"]),
    Index(value = ["status"]),
    Index(value = ["timestamp"]),
  ],
)
data class SmsMessageEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "user_id") val userId: Long?,
  val direction: String,
  @ColumnInfo(name = "phone_e164") val phoneE164: String,
  val body: String,
  @ColumnInfo(name = "segments_count") val segmentsCount: Int,
  val status: String,
  val timestamp: Long,
)

@Entity(
  tableName = "sms_queue",
  indices = [
    Index(value = ["user_id"]),
    Index(value = ["status"]),
    Index(value = ["priority", "scheduled_at"]),
  ],
)
data class SmsQueueEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(name = "user_id") val userId: Long?,
  @ColumnInfo(name = "phone_e164") val phoneE164: String,
  val payload: String,
  val priority: Int,
  @ColumnInfo(name = "retry_count") val retryCount: Int,
  val status: String,
  @ColumnInfo(name = "scheduled_at") val scheduledAt: Long,
  @ColumnInfo(name = "last_error") val lastError: String?,
)

@Entity(
  tableName = "audit_log",
  indices = [Index(value = ["created_at"])],
)
data class AuditLogEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val actor: String,
  @ColumnInfo(name = "action_type") val actionType: String,
  val details: String,
  @ColumnInfo(name = "created_at") val createdAt: Long,
)
