package com.example.domain.protocol

import com.example.domain.model.SmsEncoding

data class SmsSegmentInfo(
  val encoding: SmsEncoding,
  val unitCount: Int,
  val segmentCount: Int,
  val singleLimit: Int,
  val concatLimit: Int,
)

object SmsCodec {
  const val GSM7_SINGLE_LIMIT = 160
  const val GSM7_CONCAT_LIMIT = 153
  const val UCS2_SINGLE_LIMIT = 70
  const val UCS2_CONCAT_LIMIT = 67

  private val GSM7_BASIC = setOf(
    '@', '£', '$', '¥', 'è', 'é', 'ù', 'ì', 'ò', 'Ç', '\n', 'Ø', 'ø', '\r', 'Å', 'å',
    'Δ', '_', 'Φ', 'Γ', 'Λ', 'Ω', 'Π', 'Ψ', 'Σ', 'Θ', 'Ξ', 'Æ', 'æ', 'ß', 'É', ' ',
    '!', '"', '#', '¤', '%', '&', '\'', '(', ')', '*', '+', ',', '-', '.', '/',
    '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', ':', ';', '<', '=', '>', '?',
    '¡', 'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M', 'N', 'O',
    'P', 'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z', 'Ä', 'Ö', 'Ñ', 'Ü', '§',
    '¿', 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h', 'i', 'j', 'k', 'l', 'm', 'n', 'o',
    'p', 'q', 'r', 's', 't', 'u', 'v', 'w', 'x', 'y', 'z', 'ä', 'ö', 'ñ', 'ü', 'à',
  )

  private val GSM7_EXTENDED = setOf('^', '{', '}', '\\', '[', '~', ']', '|', '€')

  fun detectEncoding(text: String): SmsEncoding {
    for (ch in text) {
      if (ch !in GSM7_BASIC && ch !in GSM7_EXTENDED) {
        return SmsEncoding.UCS_2
      }
    }
    return SmsEncoding.GSM_7
  }

  fun septetLength(text: String): Int {
    var total = 0
    for (ch in text) {
      total += if (ch in GSM7_EXTENDED) 2 else 1
    }
    return total
  }

  fun measure(text: String): SmsSegmentInfo {
    val encoding = detectEncoding(text)
    if (encoding == SmsEncoding.GSM_7) {
      val septets = septetLength(text)
      val segments = when {
        septets == 0 -> 1
        septets <= GSM7_SINGLE_LIMIT -> 1
        else -> (septets + GSM7_CONCAT_LIMIT - 1) / GSM7_CONCAT_LIMIT
      }
      return SmsSegmentInfo(
        encoding = encoding,
        unitCount = septets,
        segmentCount = segments,
        singleLimit = GSM7_SINGLE_LIMIT,
        concatLimit = GSM7_CONCAT_LIMIT,
      )
    } else {
      val chars = text.length
      val segments = when {
        chars == 0 -> 1
        chars <= UCS2_SINGLE_LIMIT -> 1
        else -> (chars + UCS2_CONCAT_LIMIT - 1) / UCS2_CONCAT_LIMIT
      }
      return SmsSegmentInfo(
        encoding = encoding,
        unitCount = chars,
        segmentCount = segments,
        singleLimit = UCS2_SINGLE_LIMIT,
        concatLimit = UCS2_CONCAT_LIMIT,
      )
    }
  }
}
