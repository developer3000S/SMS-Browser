package com.example.clientui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.domain.model.IpcCommandRequest
import com.example.domain.model.IpcCommandResponse
import com.example.domain.model.IpcMessageDto
import com.example.domain.model.IpcMessagesResponse
import com.example.domain.model.IpcServerStatusResponse
import com.example.domain.model.IpcTgAuthCodeRequest
import com.example.domain.model.IpcTgAuthPasswordRequest
import com.example.domain.model.IpcTgAuthStartRequest
import com.example.domain.model.IpcTgAuthStatusResponse
import com.example.domain.model.IpcTgChatsResponse
import com.example.domain.model.IpcTgFilterUpdateRequest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

interface ClientGatewayTransport {
  suspend fun getServerStatus(baseUrl: String, token: String): Result<IpcServerStatusResponse>
  suspend fun sendCommand(baseUrl: String, token: String, request: IpcCommandRequest): Result<IpcCommandResponse>
  suspend fun fetchMessages(baseUrl: String, token: String, userPhone: String): Result<List<IpcMessageDto>>
  suspend fun startTelegramAuth(baseUrl: String, token: String, req: IpcTgAuthStartRequest): Result<IpcTgAuthStatusResponse>
  suspend fun submitTelegramCode(baseUrl: String, token: String, req: IpcTgAuthCodeRequest): Result<IpcTgAuthStatusResponse>
  suspend fun submitTelegramPassword(baseUrl: String, token: String, req: IpcTgAuthPasswordRequest): Result<IpcTgAuthStatusResponse>
  suspend fun getTelegramChats(baseUrl: String, token: String, userPhone: String): Result<IpcTgChatsResponse>
  suspend fun updateTelegramFilters(baseUrl: String, token: String, req: IpcTgFilterUpdateRequest): Result<Unit>
}

class HttpIpcClientTransport : ClientGatewayTransport {
  private val json = Json { ignoreUnknownKeys = true }
  private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
  private val client = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()

  override suspend fun getServerStatus(baseUrl: String, token: String): Result<IpcServerStatusResponse> =
    getJson("${baseUrl.trimEnd('/')}/api/v1/status", token)

  override suspend fun sendCommand(
    baseUrl: String,
    token: String,
    request: IpcCommandRequest,
  ): Result<IpcCommandResponse> = postJson("${baseUrl.trimEnd('/')}/api/v1/command", token, request)

  override suspend fun fetchMessages(
    baseUrl: String,
    token: String,
    userPhone: String,
  ): Result<List<IpcMessageDto>> {
    val encoded = Uri.encode(userPhone)
    return getJson<IpcMessagesResponse>("${baseUrl.trimEnd('/')}/api/v1/messages?phone=$encoded", token)
      .map { it.messages }
  }

  override suspend fun startTelegramAuth(
    baseUrl: String,
    token: String,
    req: IpcTgAuthStartRequest,
  ): Result<IpcTgAuthStatusResponse> = postJson("${baseUrl.trimEnd('/')}/api/v1/telegram/auth/start", token, req)

  override suspend fun submitTelegramCode(
    baseUrl: String,
    token: String,
    req: IpcTgAuthCodeRequest,
  ): Result<IpcTgAuthStatusResponse> = postJson("${baseUrl.trimEnd('/')}/api/v1/telegram/auth/code", token, req)

  override suspend fun submitTelegramPassword(
    baseUrl: String,
    token: String,
    req: IpcTgAuthPasswordRequest,
  ): Result<IpcTgAuthStatusResponse> = postJson("${baseUrl.trimEnd('/')}/api/v1/telegram/auth/password", token, req)

  override suspend fun getTelegramChats(
    baseUrl: String,
    token: String,
    userPhone: String,
  ): Result<IpcTgChatsResponse> {
    val encoded = Uri.encode(userPhone)
    return getJson("${baseUrl.trimEnd('/')}/api/v1/telegram/chats?phone=$encoded", token)
  }

  override suspend fun updateTelegramFilters(
    baseUrl: String,
    token: String,
    req: IpcTgFilterUpdateRequest,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
      val body = json.encodeToString(req).toRequestBody(jsonMediaType)
      val httpReq = Request.Builder()
        .url("${baseUrl.trimEnd('/')}/api/v1/telegram/filters")
        .header("X-IPC-Token", token)
        .post(body)
        .build()
      client.newCall(httpReq).execute().use { resp ->
        if (!resp.isSuccessful) error("HTTP ${resp.code}: ${resp.body?.string().orEmpty()}")
      }
    }
  }

  private suspend inline fun <reified R> getJson(url: String, token: String): Result<R> =
    withContext(Dispatchers.IO) {
      runCatching {
        val req = Request.Builder().url(url).header("X-IPC-Token", token).get().build()
        client.newCall(req).execute().use { resp ->
          val text = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) error("HTTP ${resp.code}: $text")
          json.decodeFromString<R>(text)
        }
      }
    }

  private suspend inline fun <reified T, reified R> postJson(url: String, token: String, payload: T): Result<R> =
    withContext(Dispatchers.IO) {
      runCatching {
        val body = json.encodeToString(payload).toRequestBody(jsonMediaType)
        val req = Request.Builder().url(url).header("X-IPC-Token", token).post(body).build()
        client.newCall(req).execute().use { resp ->
          val text = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) error("HTTP ${resp.code}: $text")
          json.decodeFromString<R>(text)
        }
      }
    }
}

object SystemSmsIntentLauncher {
  fun hasSendSmsPermission(context: Context): Boolean {
    return androidx.core.content.ContextCompat.checkSelfPermission(
      context,
      android.Manifest.permission.SEND_SMS,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
  }

  fun sendDirectViaSmsManager(context: Context, serverPhone: String, commandText: String): Boolean {
    if (!hasSendSmsPermission(context)) return false
    val smsManager = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
      context.getSystemService(android.telephony.SmsManager::class.java)
    } else {
      @Suppress("DEPRECATION")
      android.telephony.SmsManager.getDefault()
    } ?: return false

    return runCatching {
      val parts = smsManager.divideMessage(commandText)
      if (parts.size <= 1) {
        smsManager.sendTextMessage(serverPhone, null, commandText, null, null)
      } else {
        smsManager.sendMultipartTextMessage(serverPhone, null, parts, null, null)
      }
      true
    }.getOrDefault(false)
  }

  fun openSmsComposer(context: Context, serverPhone: String, commandText: String): Boolean {
    val intent = Intent(Intent.ACTION_SENDTO).apply {
      data = Uri.parse("smsto:${Uri.encode(serverPhone)}")
      putExtra("sms_body", commandText)
    }
    return runCatching {
      context.startActivity(intent)
      true
    }.getOrDefault(false)
  }
}
