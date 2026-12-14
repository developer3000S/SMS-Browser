package com.example.domain.security

import com.example.domain.model.UserAccount
import com.example.domain.model.UserServicePermissions
import java.util.Calendar
import java.util.TimeZone

sealed interface QuotaDecision {
  data object Allowed : QuotaDecision
  data class Denied(val reason: String) : QuotaDecision
}

class QuotaGuard(
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  private val globalSendTimestamps = ArrayDeque<Long>()
  private val webRequestsPerUserDay = mutableMapOf<Pair<Long, Long>, Int>()
  private val tgNotificationsPerUserHour = mutableMapOf<Pair<Long, Long>, Int>()

  @Synchronized
  fun checkGlobalCircuitBreaker(maxSmsPerMinute: Int): QuotaDecision {
    val now = nowProvider()
    val cutoff = now - 60_000L
    while (globalSendTimestamps.isNotEmpty() && globalSendTimestamps.first() < cutoff) {
      globalSendTimestamps.removeFirst()
    }
    if (globalSendTimestamps.size >= maxSmsPerMinute) {
      return QuotaDecision.Denied("Circuit Breaker: превышен глобальный лимит ($maxSmsPerMinute SMS/мин)")
    }
    return QuotaDecision.Allowed
  }

  @Synchronized
  fun recordGlobalSmsSent(segments: Int = 1) {
    val now = nowProvider()
    repeat(segments.coerceAtLeast(1)) {
      globalSendTimestamps.addLast(now)
    }
  }

  @Synchronized
  fun isCircuitBreakerTripped(maxSmsPerMinute: Int): Boolean {
    val now = nowProvider()
    val cutoff = now - 60_000L
    while (globalSendTimestamps.isNotEmpty() && globalSendTimestamps.first() < cutoff) {
      globalSendTimestamps.removeFirst()
    }
    return globalSendTimestamps.size >= maxSmsPerMinute
  }

  fun checkDailySmsQuota(user: UserAccount, usedToday: Int): QuotaDecision {
    return if (usedToday >= user.dailySmsLimit) {
      QuotaDecision.Denied("Исчерпан суточный лимит SMS (${user.dailySmsLimit})")
    } else {
      QuotaDecision.Allowed
    }
  }

  @Synchronized
  fun consumeWebQuota(permissions: UserServicePermissions): QuotaDecision {
    val dayBucket = nowProvider() / 86_400_000L
    val key = permissions.userId to dayBucket
    val used = webRequestsPerUserDay[key] ?: 0
    if (used >= permissions.dailyWebLimit) {
      return QuotaDecision.Denied("Исчерпан суточный лимит WEB-запросов (${permissions.dailyWebLimit})")
    }
    webRequestsPerUserDay[key] = used + 1
    return QuotaDecision.Allowed
  }

  @Synchronized
  fun consumeTgNotificationQuota(permissions: UserServicePermissions): QuotaDecision {
    if (isInQuietHours(permissions.quietHoursStartHour, permissions.quietHoursEndHour)) {
      return QuotaDecision.Denied("Активны тихие часы уведомлений")
    }
    val hourBucket = nowProvider() / 3_600_000L
    val key = permissions.userId to hourBucket
    val used = tgNotificationsPerUserHour[key] ?: 0
    if (used >= permissions.hourlyTgLimit) {
      return QuotaDecision.Denied("Исчерпан часовой лимит TG-уведомлений (${permissions.hourlyTgLimit})")
    }
    tgNotificationsPerUserHour[key] = used + 1
    return QuotaDecision.Allowed
  }

  fun isInQuietHours(startHour: Int?, endHour: Int?): Boolean {
    if (startHour == null || endHour == null) return false
    val cal = Calendar.getInstance(TimeZone.getDefault()).apply {
      timeInMillis = nowProvider()
    }
    val currentHour = cal.get(Calendar.HOUR_OF_DAY)
    return if (startHour == endHour) {
      false
    } else if (startHour < endHour) {
      currentHour in startHour until endHour
    } else {
      currentHour >= startHour || currentHour < endHour
    }
  }
}
