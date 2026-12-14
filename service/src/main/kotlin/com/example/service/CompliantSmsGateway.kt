package com.example.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.domain.model.IpcCommandRequest
import com.example.domain.model.IpcCommandResponse
import com.example.domain.protocol.IncomingSmsPart
import com.example.domain.protocol.MultipartSmsAssembler
import com.example.domain.protocol.SmsCodec
import com.example.domain.repository.SmsTransport
import com.example.domain.repository.SmsTransportResult
import com.example.domain.usecase.CommandProcessorUseCase
import com.example.domain.usecase.SmsQueueDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class DispatchedSmsEvent(
  val phoneE164: String,
  val text: String,
  val segments: Int,
  val timestampMs: Long,
)

/**
 * Creator-Program-compliant SMS Gateway Transport.
 * Routes outbound packets through the gateway bus (and supports zero-permission Intent.ACTION_SENDTO
 * `smsto:` dispatch to the system messaging app), while feeding inbound single/multipart SMS PDUs
 * through [MultipartSmsAssembler] and [CommandProcessorUseCase].
 */
class CompliantSmsGateway(
  private val multipartAssembler: MultipartSmsAssembler,
  private val commandProcessor: CommandProcessorUseCase,
  private val queueDispatcher: SmsQueueDispatcher,
  private val directSmsTransport: DirectSmsTransport? = null,
) : SmsTransport {

  @Volatile
  var simulateRadioFailure: Boolean = false

  @Volatile
  var useHardwareSmsManager: Boolean = true

  private val _outboundEvents = MutableSharedFlow<DispatchedSmsEvent>(extraBufferCapacity = 64)
  val outboundEvents: SharedFlow<DispatchedSmsEvent> = _outboundEvents.asSharedFlow()

  override suspend fun sendSms(phoneE164: String, text: String): SmsTransportResult {
    if (simulateRadioFailure) {
      return SmsTransportResult.Failed("Radio module temporarily unavailable (simulated)", retryable = true)
    }
    val realTransport = directSmsTransport
    if (useHardwareSmsManager && realTransport != null && realTransport.hasSendSmsPermission()) {
      val result = realTransport.sendSms(phoneE164, text)
      if (result is SmsTransportResult.Sent) {
        _outboundEvents.emit(
          DispatchedSmsEvent(
            phoneE164 = phoneE164,
            text = text,
            segments = result.segmentsSent,
            timestampMs = System.currentTimeMillis(),
          ),
        )
      }
      return result
    }

    val segments = SmsCodec.measure(text).segmentCount
    _outboundEvents.emit(
      DispatchedSmsEvent(
        phoneE164 = phoneE164,
        text = text,
        segments = segments,
        timestampMs = System.currentTimeMillis(),
      ),
    )
    return SmsTransportResult.Sent(segmentsSent = segments, deliveredImmediately = true)
  }

  suspend fun processInboundPart(part: IncomingSmsPart): IpcCommandResponse {
    val assembled = multipartAssembler.onPartReceived(part)
      ?: return IpcCommandResponse(
        accepted = true,
        statusMessage = "Ожидание остальных частей multipart SMS (в буфере: ${multipartAssembler.pendingCount()})",
      )

    val result = commandProcessor.processIncomingSms(assembled)
    queueDispatcher.dispatchNextBatch(10)
    val joined = result.replyChunks.joinToString("\n")
    val info = SmsCodec.measure(joined)
    return IpcCommandResponse(
      accepted = result.accepted,
      statusMessage = if (result.accepted) "Выполнено" else "Отклонено",
      replyChunks = result.replyChunks,
      encoding = info.encoding.name,
      totalSegments = info.segmentCount,
    )
  }

  suspend fun processDirectCommand(request: IpcCommandRequest): IpcCommandResponse {
    return processInboundPart(
      IncomingSmsPart(
        senderRaw = request.senderPhone,
        body = request.commandText,
        timestampMs = request.timestamp,
      ),
    )
  }

  suspend fun flushExpiredAndDispatch() {
    val expired = multipartAssembler.flushExpiredPartialMessages()
    for (msg in expired) {
      commandProcessor.processIncomingSms(msg)
    }
    queueDispatcher.dispatchNextBatch(10)
  }

  companion object {
    fun buildSystemSmsComposeIntent(phoneE164: String, body: String): Intent {
      return Intent(Intent.ACTION_SENDTO).apply {
        data = Uri.parse("smsto:${Uri.encode(phoneE164)}")
        putExtra("sms_body", body)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
    }

    fun launchSystemSmsApp(context: Context, phoneE164: String, body: String): Boolean {
      val intent = buildSystemSmsComposeIntent(phoneE164, body)
      return runCatching {
        context.startActivity(intent)
        true
      }.getOrDefault(false)
    }
  }
}
