package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
  @Query("SELECT * FROM users ORDER BY created_at DESC")
  fun observeAll(): Flow<List<UserEntity>>

  @Query("SELECT * FROM users")
  suspend fun getAllSync(): List<UserEntity>

  @Query("SELECT * FROM users WHERE phone_e164 = :phone LIMIT 1")
  suspend fun findByPhone(phone: String): UserEntity?

  @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
  suspend fun findById(id: Long): UserEntity?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insert(entity: UserEntity): Long

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: UserEntity): Long

  @Query("UPDATE users SET status = :status WHERE id = :userId")
  suspend fun updateStatus(userId: Long, status: String)

  @Query("UPDATE users SET daily_sms_limit = :limit WHERE id = :userId")
  suspend fun updateDailySmsLimit(userId: Long, limit: Int)

  @Query("SELECT COUNT(*) FROM users WHERE status = 'ACTIVE'")
  suspend fun countActive(): Int
}

@Dao
interface InviteDao {
  @Query("SELECT * FROM invites ORDER BY created_at DESC")
  fun observeAll(): Flow<List<InviteEntity>>

  @Query("SELECT * FROM invites WHERE code = :code LIMIT 1")
  suspend fun findByCode(code: String): InviteEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: InviteEntity)

  @Query(
    "UPDATE invites SET used_by_user_id = :userId WHERE code = :code AND used_by_user_id IS NULL AND expires_at >= :nowMs",
  )
  suspend fun consumeIfUnused(code: String, userId: Long, nowMs: Long): Int
}

@Dao
interface UserServiceDao {
  @Query("SELECT * FROM user_services")
  fun observeAll(): Flow<List<UserServiceEntity>>

  @Query("SELECT * FROM user_services WHERE user_id = :userId LIMIT 1")
  suspend fun findByUserId(userId: Long): UserServiceEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: UserServiceEntity)
}

@Dao
interface TelegramAccountDao {
  @Query("SELECT * FROM telegram_accounts ORDER BY id DESC")
  fun observeAll(): Flow<List<TelegramAccountEntity>>

  @Query("SELECT * FROM telegram_accounts WHERE user_id = :userId LIMIT 1")
  suspend fun findByUserId(userId: Long): TelegramAccountEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: TelegramAccountEntity): Long

  @Query("DELETE FROM telegram_accounts WHERE user_id = :userId")
  suspend fun deleteByUserId(userId: Long)
}

@Dao
interface TelegramSubscriptionDao {
  @Query("SELECT * FROM telegram_subscriptions WHERE user_id = :userId ORDER BY id DESC")
  fun observeForUser(userId: Long): Flow<List<TelegramSubscriptionEntity>>

  @Query("SELECT * FROM telegram_subscriptions WHERE user_id = :userId")
  suspend fun getForUser(userId: Long): List<TelegramSubscriptionEntity>

  @Query("SELECT * FROM telegram_subscriptions WHERE is_active = 1")
  suspend fun getAllActive(): List<TelegramSubscriptionEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: TelegramSubscriptionEntity)

  @Query("UPDATE telegram_subscriptions SET is_active = 0 WHERE user_id = :userId AND chat_id = :chatId")
  suspend fun deactivate(userId: Long, chatId: Long)

  @Query("UPDATE telegram_subscriptions SET last_msg_id = :lastMsgId WHERE user_id = :userId AND chat_id = :chatId")
  suspend fun updateLastMsgId(userId: Long, chatId: Long, lastMsgId: Long)
}

@Dao
interface WebSessionDao {
  @Query("SELECT * FROM web_sessions WHERE user_id = :userId LIMIT 1")
  suspend fun findByUserId(userId: Long): WebSessionEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: WebSessionEntity)
}

@Dao
interface WebHistoryDao {
  @Query("SELECT * FROM web_history WHERE user_id = :userId ORDER BY visited_at ASC, id ASC")
  suspend fun getForUser(userId: Long): List<WebHistoryEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: WebHistoryEntity): Long
}

@Dao
interface SmsMessageDao {
  @Query("SELECT * FROM sms_messages ORDER BY timestamp DESC, id DESC LIMIT 250")
  fun observeRecent(): Flow<List<SmsMessageEntity>>

  @Query("SELECT * FROM sms_messages WHERE phone_e164 = :phone ORDER BY timestamp DESC, id DESC LIMIT 200")
  fun observeForPhone(phone: String): Flow<List<SmsMessageEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: SmsMessageEntity): Long

  @Query("SELECT COALESCE(SUM(segments_count), 0) FROM sms_messages WHERE direction = :direction AND timestamp >= :dayStartMs")
  suspend fun countTodayByDirection(direction: String, dayStartMs: Long): Int

  @Query("SELECT COALESCE(SUM(segments_count), 0) FROM sms_messages WHERE user_id = :userId AND direction = 'OUT' AND timestamp >= :dayStartMs")
  suspend fun countUserOutboundToday(userId: Long, dayStartMs: Long): Int
}

@Dao
interface SmsQueueDao {
  @Query("SELECT * FROM sms_queue ORDER BY CASE WHEN status = 'PENDING' THEN 0 ELSE 1 END, priority ASC, scheduled_at ASC, id ASC LIMIT 200")
  fun observeAll(): Flow<List<SmsQueueEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: SmsQueueEntity): Long

  @Query("SELECT * FROM sms_queue WHERE status = 'PENDING' ORDER BY priority ASC, scheduled_at ASC, id ASC LIMIT :limit")
  suspend fun getPendingBatch(limit: Int): List<SmsQueueEntity>

  @Query("UPDATE sms_queue SET status = :status, retry_count = :retryCount, scheduled_at = :scheduledAt, last_error = :lastError WHERE id = :id")
  suspend fun updateStatus(id: Long, status: String, retryCount: Int, scheduledAt: Long, lastError: String?)

  @Query("SELECT COUNT(*) FROM sms_queue WHERE status = 'PENDING'")
  suspend fun countPending(): Int
}

@Dao
interface AuditLogDao {
  @Query("SELECT * FROM audit_log ORDER BY created_at DESC, id DESC LIMIT :limit")
  fun observeRecent(limit: Int): Flow<List<AuditLogEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(entity: AuditLogEntity): Long
}
