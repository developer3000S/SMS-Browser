package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Provides runtime bindings from the Application container to background services and WorkManager
 * workers without creating circular module dependencies.
 */
object ServerRuntimeBridge {
  @Volatile
  var onTickQueue: (suspend () -> Unit)? = null

  @Volatile
  var onRecoverAfterBoot: (suspend () -> Unit)? = null

  @Volatile
  var onIncomingSmsPdu: (suspend (com.example.domain.protocol.IncomingSmsPart) -> Unit)? = null

  @Volatile
  var onDeliveryReceipt: ((phoneE164: String, delivered: Boolean) -> Unit)? = null

  private val _isServiceRunning = MutableStateFlow(false)
  val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

  private val _startedAtMs = MutableStateFlow(0L)
  val startedAtMs: StateFlow<Long> = _startedAtMs.asStateFlow()

  internal fun markRunning(running: Boolean) {
    _isServiceRunning.value = running
    _startedAtMs.value = if (running) System.currentTimeMillis() else 0L
  }
}

class ServerForegroundService : Service() {
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var workerJob: Job? = null

  override fun onCreate() {
    super.onCreate()
    ensureChannel()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP) {
      ServerRuntimeBridge.markRunning(false)
      stopForeground(STOP_FOREGROUND_REMOVE)
      stopSelf()
      return START_NOT_STICKY
    }

    startForeground(NOTIFICATION_ID, buildNotification("Шлюз SMS Browser активен (24/7)"))
    ServerRuntimeBridge.markRunning(true)

    if (workerJob?.isActive != true) {
      workerJob = serviceScope.launch {
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        while (isActive) {
          val wakeLock = powerManager?.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "SmsBrowser::QueueDispatchWakeLock",
          )
          try {
            wakeLock?.acquire(10_000L)
            ServerRuntimeBridge.onTickQueue?.invoke()
          } finally {
            if (wakeLock?.isHeld == true) {
              runCatching { wakeLock.release() }
            }
          }
          // 1 SMS segment every 2-3 seconds per TZ 6.3
          delay(2_500L)
        }
      }
    }
    return START_STICKY
  }

  override fun onDestroy() {
    ServerRuntimeBridge.markRunning(false)
    workerJob?.cancel()
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun ensureChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      val channel = NotificationChannel(
        CHANNEL_ID,
        "SMS Browser Server",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "Фоновая служба шлюза SMS Browser"
      }
      nm.createNotificationChannel(channel)
    }
  }

  private fun buildNotification(text: String): Notification {
    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setContentTitle("SMS Browser Server")
      .setContentText(text)
      .setSmallIcon(android.R.drawable.stat_notify_chat)
      .setOngoing(true)
      .build()
  }

  companion object {
    const val CHANNEL_ID = "sms_browser_gateway_channel"
    const val NOTIFICATION_ID = 1001
    const val ACTION_START = "com.example.service.START_SERVER"
    const val ACTION_STOP = "com.example.service.STOP_SERVER"

    fun start(context: Context) {
      val intent = Intent(context, ServerForegroundService::class.java).apply {
        action = ACTION_START
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(intent)
      } else {
        context.startService(intent)
      }
    }

    fun stop(context: Context) {
      val intent = Intent(context, ServerForegroundService::class.java).apply {
        action = ACTION_STOP
      }
      context.startService(intent)
    }
  }
}

class QueueRecoveryWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
  override suspend fun doWork(): Result {
    ServerRuntimeBridge.onRecoverAfterBoot?.invoke()
    ServerRuntimeBridge.onTickQueue?.invoke()
    return Result.success()
  }

  companion object {
    private const val WORK_NAME = "sms_browser_queue_recovery"

    fun enqueueImmediateRecovery(context: Context) {
      val request = OneTimeWorkRequestBuilder<QueueRecoveryWorker>().build()
      WorkManager.getInstance(context).enqueueUniqueWork(
        WORK_NAME,
        ExistingWorkPolicy.REPLACE,
        request,
      )
    }
  }
}
