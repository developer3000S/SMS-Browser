package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class IpcCommandRequest(
  val senderPhone: String,
  val commandText: String,
  val timestamp: Long = System.currentTimeMillis(),
)

@Serializable
data class IpcCommandResponse(
  val accepted: Boolean,
  val statusMessage: String,
  val replyChunks: List<String> = emptyList(),
  val encoding: String = "UCS_2",
  val totalSegments: Int = 0,
)

@Serializable
data class IpcMessageDto(
  val id: Long,
  val direction: String,
  val phoneE164: String,
  val body: String,
  val segmentsCount: Int,
  val status: String,
  val timestamp: Long,
)

@Serializable
data class IpcMessagesResponse(
  val messages: List<IpcMessageDto> = emptyList(),
)

@Serializable
data class IpcTgAuthStartRequest(
  val userPhone: String,
  val tgPhone: String,
)

@Serializable
data class IpcTgAuthCodeRequest(
  val userPhone: String,
  val code: String,
)

@Serializable
data class IpcTgAuthPasswordRequest(
  val userPhone: String,
  val password: String,
)

@Serializable
data class IpcTgAuthStatusResponse(
  val userPhone: String,
  val authState: String,
  val username: String? = null,
  val message: String = "",
)

@Serializable
data class IpcTgChatsResponse(
  val chats: List<TelegramChatSummary> = emptyList(),
  val subscriptions: List<TelegramSubscription> = emptyList(),
)

@Serializable
data class IpcTgFilterUpdateRequest(
  val userPhone: String,
  val filterMode: String,
  val keywords: List<String> = emptyList(),
  val quietHoursStart: Int? = null,
  val quietHoursEnd: Int? = null,
)

@Serializable
data class IpcServerStatusResponse(
  val running: Boolean,
  val online: Boolean,
  val serverPhone: String,
  val activeUsers: Int,
  val activeTgSessions: Int,
  val pendingQueue: Int,
)
