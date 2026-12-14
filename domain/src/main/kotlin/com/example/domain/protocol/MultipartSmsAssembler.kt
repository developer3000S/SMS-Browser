package com.example.domain.protocol

import java.security.MessageDigest

data class IncomingSmsPart(
  val senderRaw: String,
  val body: String,
  val timestampMs: Long,
  val referenceNumber: Int? = null,
  val partIndex: Int = 1,
  val totalParts: Int = 1,
)

data class AssembledSms(
  val senderE164: String,
  val fullBody: String,
  val timestampMs: Long,
  val segmentsCount: Int,
  val deduplicationHash: String,
)

object PduDeduplicator {
  fun computeHash(senderE164: String, timestampMs: Long, body: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val input = "$senderE164|$timestampMs|$body"
    return digest.digest(input.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
  }
}

/**
 * Reassembles incoming multipart SMS PDUs by (senderE164, referenceNumber) with a 30-second
 * assembly timeout, and protects against duplicate deliveries via [PduDeduplicator].
 */
class MultipartSmsAssembler(
  private val timeoutMs: Long = 30_000L,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  private data class BufferKey(val senderE164: String, val referenceNumber: Int)

  private data class PendingMultipart(
    val totalParts: Int,
    val createdAt: Long,
    val parts: MutableMap<Int, String> = mutableMapOf(),
  )

  private val pendingBuffers = mutableMapOf<BufferKey, PendingMultipart>()
  private val recentHashes = LinkedHashMap<String, Long>()

  @Synchronized
  fun onPartReceived(part: IncomingSmsPart): AssembledSms? {
    val sender = PhoneNormalizer.normalize(part.senderRaw) ?: return null
    val now = nowProvider()
    pruneExpired(now)

    if (part.totalParts <= 1 || part.referenceNumber == null) {
      val hash = PduDeduplicator.computeHash(sender, part.timestampMs, part.body)
      if (!registerHashIfNew(hash, now)) return null
      return AssembledSms(
        senderE164 = sender,
        fullBody = part.body.trim(),
        timestampMs = part.timestampMs,
        segmentsCount = 1,
        deduplicationHash = hash,
      )
    }

    val key = BufferKey(sender, part.referenceNumber)
    val buffer = pendingBuffers.getOrPut(key) {
      PendingMultipart(totalParts = part.totalParts, createdAt = now)
    }
    buffer.parts[part.partIndex] = part.body

    if (buffer.parts.size >= buffer.totalParts) {
      pendingBuffers.remove(key)
      val fullBody = (1..buffer.totalParts).joinToString("") { idx -> buffer.parts[idx].orEmpty() }.trim()
      val hash = PduDeduplicator.computeHash(sender, part.timestampMs, fullBody)
      if (!registerHashIfNew(hash, now)) return null
      return AssembledSms(
        senderE164 = sender,
        fullBody = fullBody,
        timestampMs = part.timestampMs,
        segmentsCount = buffer.totalParts,
        deduplicationHash = hash,
      )
    }
    return null
  }

  @Synchronized
  fun flushExpiredPartialMessages(): List<AssembledSms> {
    val now = nowProvider()
    val expiredKeys = pendingBuffers.entries
      .filter { now - it.value.createdAt >= timeoutMs }
      .map { it.key }

    return expiredKeys.mapNotNull { key ->
      val buf = pendingBuffers.remove(key) ?: return@mapNotNull null
      val joined = buf.parts.toSortedMap().values.joinToString("").trim()
      if (joined.isEmpty()) return@mapNotNull null
      val hash = PduDeduplicator.computeHash(key.senderE164, buf.createdAt, joined)
      if (!registerHashIfNew(hash, now)) return@mapNotNull null
      AssembledSms(
        senderE164 = key.senderE164,
        fullBody = joined,
        timestampMs = buf.createdAt,
        segmentsCount = buf.parts.size,
        deduplicationHash = hash,
      )
    }
  }

  @Synchronized
  fun pendingCount(): Int = pendingBuffers.size

  private fun pruneExpired(now: Long) {
    val iterator = recentHashes.entries.iterator()
    while (iterator.hasNext()) {
      val entry = iterator.next()
      if (now - entry.value > 300_000L) {
        iterator.remove()
      }
    }
  }

  private fun registerHashIfNew(hash: String, now: Long): Boolean {
    if (recentHashes.containsKey(hash)) return false
    recentHashes[hash] = now
    return true
  }
}
