package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.domain.protocol.IncomingSmsPart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Intercepts incoming `android.provider.Telephony.SMS_RECEIVED` broadcasts, joins PDUs from the
 * same originating sender, and dispatches them asynchronously into the server's
 * [MultipartSmsAssembler] and [CommandProcessorUseCase] pipeline.
 */
class SmsIncomingReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent?) {
    if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return

    val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
    if (messages.isNullOrEmpty()) return

    val groupedBySender = LinkedHashMap<String, Pair<Long, StringBuilder>>()
    for (sms in messages) {
      val sender = sms.originatingAddress?.trim().orEmpty()
      if (sender.isEmpty()) continue
      val body = sms.displayMessageBody ?: sms.messageBody ?: ""
      val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
      val existing = groupedBySender[sender]
      if (existing == null) {
        groupedBySender[sender] = ts to StringBuilder(body)
      } else {
        existing.second.append(body)
      }
    }

    if (groupedBySender.isEmpty()) return

    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        val handler = ServerRuntimeBridge.onIncomingSmsPdu
        if (handler != null) {
          for ((sender, pair) in groupedBySender) {
            handler.invoke(
              IncomingSmsPart(
                senderRaw = sender,
                body = pair.second.toString(),
                timestampMs = pair.first,
              ),
            )
          }
        }
      } finally {
        pendingResult.finish()
      }
    }
  }
}
