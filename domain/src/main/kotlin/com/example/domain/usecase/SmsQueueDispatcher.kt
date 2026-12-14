package com.example.domain.usecase

import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsDirection
import com.example.domain.model.SmsMessageRecord
import com.example.domain.protocol.SmsCodec
import com.example.domain.repository.AuditLogRepository
import com.example.domain.repository.ConfigRepository
import com.example.domain.repository.SmsMessageRepository
import com.example.domain.repository.SmsQueueRepository
import com.example.domain.repository.SmsTransport
import com.example.domain.repository.SmsTransportResult
import com.example.domain.security.QuotaDecision
import com.example.domain.security.QuotaGuard

/**
 * Processes prioritized outbound SMS queue (P1 -> P4) with exponential backoff retries (up to 3
 * attempts) and global Circuit Breaker enforcement.
 */
class SmsQueueDispatcher(
  private val smsQueueRepository: SmsQueueRepository,
  private val smsMessageRepository: SmsMessageRepository,
  private val auditLogRepository: AuditLogRepository,
  private val configRepository: ConfigRepository,
  private val smsTransport: SmsTransport,
  private val quotaGuard: QuotaGuard,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  suspend fun dispatchNextBatch(batchSize: Int = 10): Int {
    val config = configRepository.getConfig()
    val pending = smsQueueRepository.getPendingBatch(batchSize)
    var processed = 0

    for (item in pending) {
      val now = nowProvider()
      if (item.scheduledAt > now) continue

      if (quotaGuard.checkGlobalCircuitBreaker(config.circuitBreakerMaxSmsPerMinute) is QuotaDecision.Denied) {
        auditLogRepository.log("SYSTEM", "CIRCUIT_BREAKER_TRIPPED", "Paused queue dispatch due to SMS/min cap")
        break
      }

      val result = smsTransport.sendSms(item.phoneE164, item.payload)
      val segments = SmsCodec.measure(item.payload).segmentCount

      when (result) {
        is SmsTransportResult.Sent -> {
          quotaGuard.recordGlobalSmsSent(result.segmentsSent)
          val finalStatus = if (result.deliveredImmediately) {
            SmsDeliveryStatus.DELIVERED
          } else {
            SmsDeliveryStatus.SENT
          }
          smsQueueRepository.updateStatus(
            id = item.id,
            status = finalStatus,
            retryCount = item.retryCount,
            scheduledAt = item.scheduledAt,
            lastError = null,
          )
          smsMessageRepository.insertMessage(
            SmsMessageRecord(
              userId = item.userId,
              direction = SmsDirection.OUT,
              phoneE164 = item.phoneE164,
              body = item.payload,
              segmentsCount = segments,
              status = finalStatus,
              timestamp = now,
            ),
          )
          processed++
        }
        is SmsTransportResult.Failed -> {
          val nextRetry = item.retryCount + 1
          if (!result.retryable || nextRetry >= MAX_RETRIES) {
            smsQueueRepository.updateStatus(
              id = item.id,
              status = SmsDeliveryStatus.FAILED,
              retryCount = nextRetry,
              scheduledAt = now,
              lastError = result.errorMessage,
            )
            smsMessageRepository.insertMessage(
              SmsMessageRecord(
                userId = item.userId,
                direction = SmsDirection.OUT,
                phoneE164 = item.phoneE164,
                body = item.payload,
                segmentsCount = segments,
                status = SmsDeliveryStatus.FAILED,
                timestamp = now,
              ),
            )
            auditLogRepository.log(item.phoneE164, "SMS_SEND_FAILED", result.errorMessage)
          } else {
            // Exponential backoff: 2s, 4s, 8s
            val delayMs = (1L shl nextRetry) * 1_000L
            smsQueueRepository.updateStatus(
              id = item.id,
              status = SmsDeliveryStatus.PENDING,
              retryCount = nextRetry,
              scheduledAt = now + delayMs,
              lastError = result.errorMessage,
            )
          }
        }
      }
    }
    return processed
  }

  companion object {
    const val MAX_RETRIES = 3
  }
}
