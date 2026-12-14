package com.example.service

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.domain.protocol.SmsCodec
import com.example.domain.repository.SmsTransport
import com.example.domain.repository.SmsTransportResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Hardware SmsManager transport for direct APK deployment.
 * Uses multipart segmentation via [SmsManager.divideMessage] and tracks SENT / DELIVERED
 * PendingIntent callbacks per segment.
 */
class DirectSmsTransport(
  private val context: Context,
) : SmsTransport {

  private val sentWaiters = ConcurrentHashMap<String, CompletableDeferred<Int>>()
  private val requestCodeSeq = AtomicInteger(10_000)

  @Volatile
  private var receiversRegistered = false

  private val sentReceiver = object : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
      val txId = intent.getStringExtra(EXTRA_TX_ID) ?: return
      sentWaiters.remove(txId)?.complete(resultCode)
    }
  }

  private val deliveredReceiver = object : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
      val phone = intent.getStringExtra(EXTRA_PHONE) ?: return
      val delivered = resultCode == Activity.RESULT_OK
      ServerRuntimeBridge.onDeliveryReceipt?.invoke(phone, delivered)
    }
  }

  fun ensureReceiversRegistered() {
    if (receiversRegistered) return
    synchronized(this) {
      if (receiversRegistered) return
      val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Context.RECEIVER_NOT_EXPORTED
      } else {
        0
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.registerReceiver(sentReceiver, IntentFilter(ACTION_SMS_SENT), flags)
        context.registerReceiver(deliveredReceiver, IntentFilter(ACTION_SMS_DELIVERED), flags)
      } else {
        @Suppress("UnspecifiedRegisterReceiverFlag")
        context.registerReceiver(sentReceiver, IntentFilter(ACTION_SMS_SENT))
        @Suppress("UnspecifiedRegisterReceiverFlag")
        context.registerReceiver(deliveredReceiver, IntentFilter(ACTION_SMS_DELIVERED))
      }
      receiversRegistered = true
    }
  }

  fun hasSendSmsPermission(): Boolean {
    return ContextCompat.checkSelfPermission(
      context,
      android.Manifest.permission.SEND_SMS,
    ) == PackageManager.PERMISSION_GRANTED
  }

  override suspend fun sendSms(phoneE164: String, text: String): SmsTransportResult {
    if (!hasSendSmsPermission()) {
      return SmsTransportResult.Failed("Отсутствует разрешение SEND_SMS", retryable = false)
    }
    ensureReceiversRegistered()

    val smsManager = resolveSmsManager()
      ?: return SmsTransportResult.Failed("SmsManager недоступен на устройстве", retryable = false)

    return try {
      val parts: ArrayList<String> = smsManager.divideMessage(text)
      val segmentsCount = parts.size.coerceAtLeast(SmsCodec.measure(text).segmentCount)
      val txId = UUID.randomUUID().toString()
      val sentDeferred = CompletableDeferred<Int>()
      sentWaiters[txId] = sentDeferred

      val sentIntents = ArrayList<PendingIntent>(parts.size)
      val deliveredIntents = ArrayList<PendingIntent>(parts.size)

      for (idx in parts.indices) {
        val sentIntent = Intent(ACTION_SMS_SENT).apply {
          setPackage(context.packageName)
          putExtra(EXTRA_TX_ID, txId)
          putExtra(EXTRA_PART_INDEX, idx)
          putExtra(EXTRA_PHONE, phoneE164)
        }
        val deliveredIntent = Intent(ACTION_SMS_DELIVERED).apply {
          setPackage(context.packageName)
          putExtra(EXTRA_TX_ID, txId)
          putExtra(EXTRA_PART_INDEX, idx)
          putExtra(EXTRA_PHONE, phoneE164)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

        sentIntents.add(
          PendingIntent.getBroadcast(
            context,
            requestCodeSeq.incrementAndGet(),
            sentIntent,
            piFlags,
          ),
        )
        deliveredIntents.add(
          PendingIntent.getBroadcast(
            context,
            requestCodeSeq.incrementAndGet(),
            deliveredIntent,
            piFlags,
          ),
        )
      }

      if (parts.size <= 1) {
        smsManager.sendTextMessage(
          phoneE164,
          null,
          parts.firstOrNull() ?: text,
          sentIntents.first(),
          deliveredIntents.first(),
        )
      } else {
        smsManager.sendMultipartTextMessage(
          phoneE164,
          null,
          parts,
          sentIntents,
          deliveredIntents,
        )
      }

      val resultCode = withTimeoutOrNull(12_000L) { sentDeferred.await() }
      sentWaiters.remove(txId)

      when (resultCode) {
        null -> SmsTransportResult.Sent(segmentsSent = segmentsCount, deliveredImmediately = false)
        Activity.RESULT_OK -> SmsTransportResult.Sent(segmentsSent = segmentsCount, deliveredImmediately = false)
        SmsManager.RESULT_ERROR_GENERIC_FAILURE,
        SmsManager.RESULT_ERROR_RADIO_OFF,
        SmsManager.RESULT_ERROR_NULL_PDU,
        SmsManager.RESULT_ERROR_NO_SERVICE -> {
          SmsTransportResult.Failed("Ошибка SmsManager (code=$resultCode)", retryable = true)
        }
        else -> SmsTransportResult.Failed("Сбой отправки SMS (code=$resultCode)", retryable = true)
      }
    } catch (se: SecurityException) {
      SmsTransportResult.Failed("SecurityException SEND_SMS: ${se.message}", retryable = false)
    } catch (e: Exception) {
      SmsTransportResult.Failed("Ошибка SmsManager: ${e.message}", retryable = true)
    }
  }

  private fun resolveSmsManager(): SmsManager? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      context.getSystemService(SmsManager::class.java)
    } else {
      @Suppress("DEPRECATION")
      SmsManager.getDefault()
    }
  }

  companion object {
    const val ACTION_SMS_SENT = "com.example.service.ACTION_SMS_SENT"
    const val ACTION_SMS_DELIVERED = "com.example.service.ACTION_SMS_DELIVERED"
    const val EXTRA_TX_ID = "extra_tx_id"
    const val EXTRA_PART_INDEX = "extra_part_index"
    const val EXTRA_PHONE = "extra_phone"
  }
}
