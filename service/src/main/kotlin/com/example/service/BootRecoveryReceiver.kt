package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Automatically resumes the server foreground service and recovers pending `sms_queue` entries
 * after device reboot (`android.intent.action.BOOT_COMPLETED`).
 */
class BootRecoveryReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
      QueueRecoveryWorker.enqueueImmediateRecovery(context)
      runCatching { ServerForegroundService.start(context) }
    }
  }
}
