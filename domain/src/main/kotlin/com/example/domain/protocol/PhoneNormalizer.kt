package com.example.domain.protocol

object PhoneNormalizer {
  private val E164_REGEX = Regex("^\\+[1-9]\\d{6,14}$")

  fun normalize(raw: String, defaultCountryCode: String = "7"): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null

    val hasPlus = trimmed.startsWith("+")
    val digits = trimmed.filter { it.isDigit() }
    if (digits.length < 7 || digits.length > 15) return null

    val candidate = when {
      hasPlus -> "+$digits"
      digits.startsWith("00") && digits.length > 8 -> "+${digits.drop(2)}"
      digits.length == 11 && digits.startsWith("8") && defaultCountryCode == "7" ->
        "+7${digits.drop(1)}"
      digits.length == 10 && defaultCountryCode == "7" ->
        "+7$digits"
      else -> "+$digits"
    }

    return candidate.takeIf { E164_REGEX.matches(it) }
  }

  fun isValidE164(phone: String): Boolean = E164_REGEX.matches(phone.trim())
}
