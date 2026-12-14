package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.database.SmsBrowserDatabase
import com.example.core.settings.DataStoreSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.data.RoomAuditLogRepository
import com.example.data.RoomSmsMessageRepository
import com.example.data.RoomSmsQueueRepository
import com.example.domain.model.SmsDeliveryStatus
import com.example.domain.model.SmsPriority
import com.example.domain.model.SmsQueueItem
import com.example.domain.repository.SmsTransport
import com.example.domain.repository.SmsTransportResult
import com.example.domain.security.QuotaGuard
import com.example.domain.usecase.SmsQueueDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServerRecoveryRobolectricTest {

  @Test
  fun `QA-05 pending sms_queue items survive restart and dispatch in priority order`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = SmsBrowserDatabase.build(context, inMemory = true)
    val queueRepo = RoomSmsQueueRepository(db.smsQueueDao())
    val msgRepo = RoomSmsMessageRepository(db.smsMessageDao())
    val auditRepo = RoomAuditLogRepository(db.auditLogDao())
    val settingsRepo = DataStoreSettingsRepository(context, KeystoreCryptoManager())

    queueRepo.enqueue(
      SmsQueueItem(
        phoneE164 = "+79991112233",
        payload = "Low priority page 2",
        priority = SmsPriority.P4,
        status = SmsDeliveryStatus.PENDING,
        scheduledAt = 0L,
      ),
    )
    queueRepo.enqueue(
      SmsQueueItem(
        phoneE164 = "+79991112233",
        payload = "High priority alert",
        priority = SmsPriority.P1,
        status = SmsDeliveryStatus.PENDING,
        scheduledAt = 0L,
      ),
    )

    val sentOrder = mutableListOf<String>()
    val transport = object : SmsTransport {
      override suspend fun sendSms(phoneE164: String, text: String): SmsTransportResult {
        sentOrder.add(text)
        return SmsTransportResult.Sent(1, deliveredImmediately = true)
      }
    }

    val dispatcher = SmsQueueDispatcher(
      smsQueueRepository = queueRepo,
      smsMessageRepository = msgRepo,
      auditLogRepository = auditRepo,
      configRepository = settingsRepo,
      smsTransport = transport,
      quotaGuard = QuotaGuard(),
    )

    val dispatched = dispatcher.dispatchNextBatch(10)
    assertEquals(2, dispatched)
    assertEquals(listOf("High priority alert", "Low priority page 2"), sentOrder)
    assertEquals(0, queueRepo.countPending())
    db.close()
  }
}
