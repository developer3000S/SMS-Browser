package com.example.integrations.ipc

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
import com.example.domain.model.TgFilterMode
import com.example.domain.protocol.PhoneNormalizer
import com.example.domain.protocol.SmsCodec
import com.example.domain.repository.ConfigRepository
import com.example.domain.repository.SmsMessageRepository
import com.example.domain.repository.SmsQueueRepository
import com.example.domain.repository.TdClientGateway
import com.example.domain.repository.TelegramRepository
import com.example.domain.repository.UserRepository
import com.example.domain.usecase.CommandProcessorUseCase
import com.example.domain.usecase.TelegramEngine
import java.io.BufferedInputStream
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Embedded REST/IPC HTTP server enabling the Client Mobile App to execute commands, read
 * segmented responses, configure Telegram filters, and perform 2FA Telegram linking over a
 * secure authenticated channel without sending 2FA secrets over plain SMS.
 */
class LocalIpcHttpServer(
  private val port: Int,
  private val authTokenProvider: () -> String,
  private val sessionRootDir: String,
  private val userRepository: UserRepository,
  private val smsMessageRepository: SmsMessageRepository,
  private val smsQueueRepository: SmsQueueRepository,
  private val telegramRepository: TelegramRepository,
  private val tdClientGateway: TdClientGateway,
  private val configRepository: ConfigRepository,
  private val telegramEngine: TelegramEngine,
  private val onCommandReceived: suspend (IpcCommandRequest) -> IpcCommandResponse,
) {
  constructor(
    port: Int,
    authToken: String,
    sessionRootDir: String,
    userRepository: UserRepository,
    smsMessageRepository: SmsMessageRepository,
    smsQueueRepository: SmsQueueRepository,
    telegramRepository: TelegramRepository,
    tdClientGateway: TdClientGateway,
    configRepository: ConfigRepository,
    telegramEngine: TelegramEngine,
    onCommandReceived: suspend (IpcCommandRequest) -> IpcCommandResponse,
  ) : this(
    port = port,
    authTokenProvider = { authToken },
    sessionRootDir = sessionRootDir,
    userRepository = userRepository,
    smsMessageRepository = smsMessageRepository,
    smsQueueRepository = smsQueueRepository,
    telegramRepository = telegramRepository,
    tdClientGateway = tdClientGateway,
    configRepository = configRepository,
    telegramEngine = telegramEngine,
    onCommandReceived = onCommandReceived,
  )
  private val json = Json { ignoreUnknownKeys = true }
  private var serverSocket: ServerSocket? = null
  private var acceptJob: Job? = null

  fun start(scope: CoroutineScope) {
    if (acceptJob?.isActive == true) return
    acceptJob = scope.launch(Dispatchers.IO) {
      runCatching {
        val socket = ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        while (isActive && !socket.isClosed) {
          val client = runCatching { socket.accept() }.getOrNull() ?: break
          launch { handleClient(client) }
        }
      }
    }
  }

  fun stop() {
    acceptJob?.cancel()
    acceptJob = null
    runCatching { serverSocket?.close() }
    serverSocket = null
  }

  private suspend fun handleClient(socket: Socket) {
    socket.use { s ->
      val input = BufferedInputStream(s.getInputStream())
      val headerLines = mutableListOf<String>()
      val lineBuf = StringBuilder()
      var prev = -1
      while (true) {
        val b = input.read()
        if (b == -1) break
        if (b == '\n'.code) {
          val line = lineBuf.toString().trimEnd('\r')
          lineBuf.clear()
          if (line.isEmpty()) break
          headerLines.add(line)
        } else {
          lineBuf.append(b.toChar())
        }
        prev = b
      }
      if (headerLines.isEmpty()) return

      val requestLine = headerLines.first().split(" ")
      val method = requestLine.getOrNull(0)?.uppercase() ?: "GET"
      val fullPath = requestLine.getOrNull(1) ?: "/"
      val path = fullPath.substringBefore("?")
      val query = fullPath.substringAfter("?", "")

      val headers = headerLines.drop(1).associate { line ->
        val idx = line.indexOf(':')
        if (idx > 0) {
          line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
        } else {
          "" to ""
        }
      }

      val expectedToken = authTokenProvider().trim()
      val token = headers["x-ipc-token"]?.trim()
      if (expectedToken.isBlank() || token != expectedToken) {
        writeHttpResponse(s, 401, """{"error":"Unauthorized IPC token"}""")
        return
      }

      val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
      val bodyText = if (contentLength > 0 && contentLength <= 262_144) {
        val buf = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
          val n = input.read(buf, read, contentLength - read)
          if (n <= 0) break
          read += n
        }
        String(buf, 0, read, Charsets.UTF_8)
      } else {
        ""
      }

      val (status, jsonBody) = routeRequest(method, path, query, bodyText)
      writeHttpResponse(s, status, jsonBody)
    }
  }

  private suspend fun routeRequest(
    method: String,
    path: String,
    query: String,
    bodyText: String,
  ): Pair<Int, String> {
    return try {
      when {
        method == "GET" && path == "/api/v1/status" -> {
          val cfg = configRepository.getConfig()
          val resp = IpcServerStatusResponse(
            running = true,
            online = true,
            serverPhone = cfg.serverPhoneNumber,
            activeUsers = userRepository.countActiveUsers(),
            activeTgSessions = tdClientGateway.activeSessionCount(),
            pendingQueue = smsQueueRepository.countPending(),
          )
          200 to json.encodeToString(resp)
        }
        method == "POST" && path == "/api/v1/command" -> {
          val req = json.decodeFromString<IpcCommandRequest>(bodyText)
          val resp = onCommandReceived(req)
          200 to json.encodeToString(resp)
        }
        method == "GET" && path == "/api/v1/messages" -> {
          val phoneParam = queryParam(query, "phone")?.let { PhoneNormalizer.normalize(it) }
          val records = if (phoneParam != null) {
            smsMessageRepository.observeMessagesForPhone(phoneParam).first()
          } else {
            smsMessageRepository.observeMessages().first()
          }
          val dtos = records.map {
            IpcMessageDto(
              id = it.id,
              direction = it.direction.name,
              phoneE164 = it.phoneE164,
              body = it.body,
              segmentsCount = it.segmentsCount,
              status = it.status.name,
              timestamp = it.timestamp,
            )
          }
          200 to json.encodeToString(IpcMessagesResponse(dtos))
        }
        method == "POST" && path == "/api/v1/telegram/auth/start" -> {
          val req = json.decodeFromString<IpcTgAuthStartRequest>(bodyText)
          val phone = PhoneNormalizer.normalize(req.userPhone)
            ?: return 400 to """{"error":"Invalid user phone"}"""
          val user = userRepository.findByPhone(phone)
            ?: return 404 to """{"error":"User not registered"}"""
          val session = telegramEngine.startAuth(user.id, sessionRootDir, req.tgPhone)
          200 to json.encodeToString(
            IpcTgAuthStatusResponse(phone, session.authState.name, session.username, "Код отправлен"),
          )
        }
        method == "POST" && path == "/api/v1/telegram/auth/code" -> {
          val req = json.decodeFromString<IpcTgAuthCodeRequest>(bodyText)
          val phone = PhoneNormalizer.normalize(req.userPhone)
            ?: return 400 to """{"error":"Invalid user phone"}"""
          val user = userRepository.findByPhone(phone)
            ?: return 404 to """{"error":"User not registered"}"""
          val session = telegramEngine.submitCode(user.id, req.code)
            ?: return 404 to """{"error":"Session not found"}"""
          200 to json.encodeToString(
            IpcTgAuthStatusResponse(phone, session.authState.name, session.username, "Код обработан"),
          )
        }
        method == "POST" && path == "/api/v1/telegram/auth/password" -> {
          val req = json.decodeFromString<IpcTgAuthPasswordRequest>(bodyText)
          val phone = PhoneNormalizer.normalize(req.userPhone)
            ?: return 400 to """{"error":"Invalid user phone"}"""
          val user = userRepository.findByPhone(phone)
            ?: return 404 to """{"error":"User not registered"}"""
          val session = telegramEngine.submitPassword(user.id, req.password)
            ?: return 404 to """{"error":"Session not found"}"""
          200 to json.encodeToString(
            IpcTgAuthStatusResponse(phone, session.authState.name, session.username, "2FA выполнена"),
          )
        }
        method == "GET" && path == "/api/v1/telegram/chats" -> {
          val phone = queryParam(query, "phone")?.let { PhoneNormalizer.normalize(it) }
            ?: return 400 to """{"error":"Missing phone"}"""
          val user = userRepository.findByPhone(phone)
            ?: return 404 to """{"error":"User not found"}"""
          val chats = tdClientGateway.listChats(user.id)
          val subs = telegramRepository.getSubscriptions(user.id)
          200 to json.encodeToString(IpcTgChatsResponse(chats, subs))
        }
        method == "POST" && path == "/api/v1/telegram/filters" -> {
          val req = json.decodeFromString<IpcTgFilterUpdateRequest>(bodyText)
          val phone = PhoneNormalizer.normalize(req.userPhone)
            ?: return 400 to """{"error":"Invalid phone"}"""
          val user = userRepository.findByPhone(phone)
            ?: return 404 to """{"error":"User not found"}"""
          val perms = userRepository.getPermissions(user.id)
            ?: return 404 to """{"error":"Permissions missing"}"""
          val mode = runCatching { TgFilterMode.valueOf(req.filterMode) }.getOrDefault(TgFilterMode.ALL)
          userRepository.updatePermissions(
            perms.copy(
              tgFilterMode = mode,
              keywords = req.keywords,
              quietHoursStartHour = req.quietHoursStart,
              quietHoursEndHour = req.quietHoursEnd,
            ),
          )
          200 to """{"status":"updated"}"""
        }
        else -> 404 to """{"error":"Not found"}"""
      }
    } catch (e: Exception) {
      400 to """{"error":"${e.message?.replace("\"", "'") ?: "Bad Request"}"}"""
    }
  }

  private fun queryParam(query: String, key: String): String? {
    return query.split("&")
      .mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx > 0) part.substring(0, idx) to java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8") else null
      }
      .firstOrNull { it.first == key }?.second
  }

  private fun writeHttpResponse(socket: Socket, status: Int, jsonBody: String) {
    val reason = when (status) {
      200 -> "OK"
      400 -> "Bad Request"
      401 -> "Unauthorized"
      404 -> "Not Found"
      else -> "Error"
    }
    val bytes = jsonBody.toByteArray(Charsets.UTF_8)
    val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
    writer.write("HTTP/1.1 $status $reason\r\n")
    writer.write("Content-Type: application/json; charset=utf-8\r\n")
    writer.write("Content-Length: ${bytes.size}\r\n")
    writer.write("Connection: close\r\n\r\n")
    writer.write(jsonBody)
    writer.flush()
  }
}
