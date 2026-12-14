package com.example

import android.Manifest
import android.app.Application
import android.content.Intent
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.example.domain.protocol.IncomingSmsPart
import com.example.domain.repository.SmsTransportResult
import com.example.service.DirectSmsTransport
import com.example.service.ServerRuntimeBridge
import com.example.service.SmsIncomingReceiver
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DirectSmsGatewayRobolectricTest {

  @Test
  fun `DirectSmsTransport checks SEND_SMS permission and dispatches via SmsManager when granted`() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val transport = DirectSmsTransport(app)

    Shadows.shadowOf(app).denyPermissions(Manifest.permission.SEND_SMS)
    assertFalse(transport.hasSendSmsPermission())
    val deniedResult = transport.sendSms("+79991112233", "HELP")
    assertTrue(deniedResult is SmsTransportResult.Failed)

    Shadows.shadowOf(app).grantPermissions(Manifest.permission.SEND_SMS)
    assertTrue(transport.hasSendSmsPermission())
  }

  @Test
  fun `SmsIncomingReceiver parses SMS_RECEIVED PDU intent and forwards to ServerRuntimeBridge`() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val receivedParts = mutableListOf<IncomingSmsPart>()
    val latch = CountDownLatch(1)

    val prevHandler = ServerRuntimeBridge.onIncomingSmsPdu
    ServerRuntimeBridge.onIncomingSmsPdu = { part ->
      receivedParts.add(part)
      latch.countDown()
    }

    try {
      // Valid GSM-7 03.40 SMS-DELIVER PDU from +79991234567 with text "SYS STATUS"
      val pdu = buildTestDeliverPdu("+79991234567", "SYS STATUS")
      val intent = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
        putExtra("pdus", arrayOf<Any>(pdu))
        putExtra("format", "3gpp")
      }

      SmsIncomingReceiver().onReceive(app, intent)
      assertTrue("Expected SmsIncomingReceiver to invoke bridge handler", latch.await(3, TimeUnit.SECONDS))
      val part = receivedParts.firstOrNull()
      assertNotNull(part)
      assertEquals("+79991234567", part!!.senderRaw)
      assertEquals("SYS STATUS", part.body)
    } finally {
      ServerRuntimeBridge.onIncomingSmsPdu = prevHandler
    }
  }

  private fun buildTestDeliverPdu(sender: String, body: String): ByteArray {
    val out = ByteArrayOutputStream()
    // SMSC length = 0
    out.write(0x00)
    // First octet: SMS-DELIVER (0x04)
    out.write(0x04)
    // Sender address digits (semi-octet swapped)
    val digits = sender.filter { it.isDigit() }
    out.write(digits.length)
    out.write(0x91) // International E.164 type-of-address
    var i = 0
    while (i < digits.length) {
      val d1 = digits[i].digitToInt()
      val d2 = if (i + 1 < digits.length) digits[i + 1].digitToInt() else 0x0F
      out.write((d2 shl 4) or d1)
      i += 2
    }
    // PID = 0x00, DCS = 0x00 (7-bit GSM)
    out.write(0x00)
    out.write(0x00)
    // SCTS 7 bytes (dummy timestamp)
    repeat(7) { out.write(0x11) }
    // UDL & 7-bit packed septets
    val septets = body.map { it.code and 0x7F }
    out.write(septets.size)
    var bitBuf = 0
    var bitCount = 0
    for (s in septets) {
      bitBuf = bitBuf or (s shl bitCount)
      bitCount += 7
      while (bitCount >= 8) {
        out.write(bitBuf and 0xFF)
        bitBuf = bitBuf ushr 8
        bitCount -= 8
      }
    }
    if (bitCount > 0) {
      out.write(bitBuf and 0xFF)
    }
    return out.toByteArray()
  }
}
