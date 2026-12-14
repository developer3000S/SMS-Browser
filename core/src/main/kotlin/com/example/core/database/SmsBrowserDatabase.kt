package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
  entities = [
    UserEntity::class,
    InviteEntity::class,
    UserServiceEntity::class,
    TelegramAccountEntity::class,
    TelegramSubscriptionEntity::class,
    WebSessionEntity::class,
    WebHistoryEntity::class,
    SmsMessageEntity::class,
    SmsQueueEntity::class,
    AuditLogEntity::class,
  ],
  version = 1,
  exportSchema = false,
)
abstract class SmsBrowserDatabase : RoomDatabase() {
  abstract fun userDao(): UserDao
  abstract fun inviteDao(): InviteDao
  abstract fun userServiceDao(): UserServiceDao
  abstract fun telegramAccountDao(): TelegramAccountDao
  abstract fun telegramSubscriptionDao(): TelegramSubscriptionDao
  abstract fun webSessionDao(): WebSessionDao
  abstract fun webHistoryDao(): WebHistoryDao
  abstract fun smsMessageDao(): SmsMessageDao
  abstract fun smsQueueDao(): SmsQueueDao
  abstract fun auditLogDao(): AuditLogDao

  companion object {
    fun build(context: Context, inMemory: Boolean = false): SmsBrowserDatabase {
      return if (inMemory) {
        Room.inMemoryDatabaseBuilder(context, SmsBrowserDatabase::class.java)
          .allowMainThreadQueries()
          .build()
      } else {
        Room.databaseBuilder(
          context.applicationContext,
          SmsBrowserDatabase::class.java,
          "sms_browser_server.db",
        ).build()
      }
    }
  }
}
