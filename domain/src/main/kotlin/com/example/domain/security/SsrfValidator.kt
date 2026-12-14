package com.example.domain.security

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

sealed interface SsrfCheckResult {
  data class Allowed(val normalizedUrl: String, val resolvedAddresses: List<InetAddress>) : SsrfCheckResult
  data class Blocked(val reason: String) : SsrfCheckResult
}

fun interface DnsResolver {
  fun resolve(host: String): List<InetAddress>
}

object SystemDnsResolver : DnsResolver {
  override fun resolve(host: String): List<InetAddress> = InetAddress.getAllByName(host).toList()
}

class SsrfValidator(
  private val dnsResolver: DnsResolver = SystemDnsResolver,
) {
  fun normalizeAndValidate(rawUrl: String): SsrfCheckResult {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return SsrfCheckResult.Blocked("URL пуст")

    val hasScheme = trimmed.contains("://") || trimmed.startsWith("file:", ignoreCase = true) ||
      trimmed.startsWith("javascript:", ignoreCase = true) ||
      trimmed.startsWith("data:", ignoreCase = true) ||
      trimmed.startsWith("ftp:", ignoreCase = true)

    val candidate = if (hasScheme) trimmed else "https://$trimmed"
    val uri = try {
      URI(candidate)
    } catch (e: Exception) {
      return SsrfCheckResult.Blocked("Некорректный формат URL")
    }

    val scheme = uri.scheme?.lowercase()
    if (scheme != "http" && scheme != "https") {
      return SsrfCheckResult.Blocked("Запрещённая схема URL: ${scheme ?: "unknown"}")
    }

    val host = uri.host?.lowercase()?.trimEnd('.')
      ?: return SsrfCheckResult.Blocked("Отсутствует хост в URL")

    if (host == "localhost" || host.endsWith(".localhost") ||
      host.endsWith(".local") || host.endsWith(".internal")
    ) {
      return SsrfCheckResult.Blocked("Локальный хост заблокирован (SSRF Guard): $host")
    }

    val resolved = try {
      dnsResolver.resolve(host)
    } catch (e: Exception) {
      return SsrfCheckResult.Blocked("Ошибка DNS-резолвинга для $host")
    }

    if (resolved.isEmpty()) {
      return SsrfCheckResult.Blocked("DNS не вернул адресов для $host")
    }

    for (addr in resolved) {
      val violation = checkAddressBlocked(addr)
      if (violation != null) {
        return SsrfCheckResult.Blocked("SSRF Guard заблокировал $host ($violation)")
      }
    }

    return SsrfCheckResult.Allowed(uri.toString(), resolved)
  }

  fun validateResolvedAddress(address: InetAddress): SsrfCheckResult {
    val violation = checkAddressBlocked(address)
    return if (violation == null) {
      SsrfCheckResult.Allowed(address.hostAddress ?: "", listOf(address))
    } else {
      SsrfCheckResult.Blocked("SSRF Guard: $violation")
    }
  }

  private fun checkAddressBlocked(address: InetAddress): String? {
    if (address.isAnyLocalAddress) return "unspecified address"
    if (address.isLoopbackAddress) return "loopback (${address.hostAddress})"
    if (address.isLinkLocalAddress) return "link-local (${address.hostAddress})"
    if (address.isSiteLocalAddress) return "private subnet (${address.hostAddress})"
    if (address.isMulticastAddress) return "multicast (${address.hostAddress})"

    return when (address) {
      is Inet4Address -> checkIpv4Bytes(address.address, address.hostAddress ?: "")
      is Inet6Address -> checkIpv6Bytes(address.address, address.hostAddress ?: "")
      else -> "unsupported address family"
    }
  }

  private fun checkIpv4Bytes(bytes: ByteArray, display: String): String? {
    if (bytes.size != 4) return "invalid IPv4"
    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    return when {
      b0 == 0 -> "0.0.0.0/8 ($display)"
      b0 == 10 -> "10.0.0.0/8 ($display)"
      b0 == 127 -> "127.0.0.0/8 ($display)"
      b0 == 169 && b1 == 254 -> "169.254.0.0/16 ($display)"
      b0 == 172 && b1 in 16..31 -> "172.16.0.0/12 ($display)"
      b0 == 192 && b1 == 168 -> "192.168.0.0/16 ($display)"
      b0 == 100 && b1 in 64..127 -> "100.64.0.0/10 CGNAT ($display)"
      b0 >= 224 -> "reserved/multicast ($display)"
      else -> null
    }
  }

  private fun checkIpv6Bytes(bytes: ByteArray, display: String): String? {
    if (bytes.size != 16) return "invalid IPv6"
    // Check IPv4-mapped IPv6 ::ffff:a.b.c.d
    val isIpv4Mapped = (0..9).all { bytes[it].toInt() == 0 } &&
      (bytes[10].toInt() and 0xFF) == 0xFF &&
      (bytes[11].toInt() and 0xFF) == 0xFF
    if (isIpv4Mapped) {
      val ipv4 = byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15])
      return checkIpv4Bytes(ipv4, display)
    }

    val b0 = bytes[0].toInt() and 0xFF
    val b1 = bytes[1].toInt() and 0xFF
    // ::1 loopback or :: unspecified
    if ((0..14).all { bytes[it].toInt() == 0 } && (bytes[15].toInt() == 0 || bytes[15].toInt() == 1)) {
      return "IPv6 loopback/unspecified ($display)"
    }
    // fc00::/7 Unique Local Address
    if ((b0 and 0xFE) == 0xFC) return "IPv6 ULA fc00::/7 ($display)"
    // fe80::/10 Link-local
    if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return "IPv6 link-local fe80::/10 ($display)"
    // ff00::/8 Multicast
    if (b0 == 0xFF) return "IPv6 multicast ($display)"
    return null
  }
}
