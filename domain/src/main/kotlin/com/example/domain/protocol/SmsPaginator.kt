package com.example.domain.protocol

import com.example.domain.model.SmsEncoding

data class PaginatedDocument(
  val logicalPages: List<String>,
  val encoding: SmsEncoding,
)

object SmsPaginator {

  /**
   * Layer 1 (Logical pagination): splits long text into logical pages so each page (including
   * its compact footer) stays within [maxSegmentsPerPage] physical SMS segments, without breaking
   * words across boundaries.
   */
  fun paginateDocument(
    title: String,
    body: String,
    maxSegmentsPerPage: Int = 3,
    footerHint: String = "WEB NEXT — далее | WEB LINKS — ссылки",
  ): PaginatedDocument {
    val cleanTitle = title.trim()
    val cleanBody = body.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
    val fullSample = if (cleanTitle.isNotEmpty()) "$cleanTitle\n$cleanBody" else cleanBody
    val encoding = SmsCodec.detectEncoding(fullSample + footerHint)

    val safeSegments = maxSegmentsPerPage.coerceIn(1, 6)
    val maxUnitsPerPage = if (encoding == SmsEncoding.GSM_7) {
      if (safeSegments == 1) SmsCodec.GSM7_SINGLE_LIMIT else safeSegments * SmsCodec.GSM7_CONCAT_LIMIT
    } else {
      if (safeSegments == 1) SmsCodec.UCS2_SINGLE_LIMIT else safeSegments * SmsCodec.UCS2_CONCAT_LIMIT
    }

    // Reserve space for footer like "\nСтр. 99/99 | WEB NEXT — далее | WEB LINKS — ссылки"
    val reservedFooterUnits = unitLength("\nСтр. 99/99 | $footerHint", encoding)
    val contentBudget = (maxUnitsPerPage - reservedFooterUnits).coerceAtLeast(32)

    val prefixTitle = if (cleanTitle.isNotEmpty()) "$cleanTitle\n" else ""
    val combinedText = if (cleanBody.isEmpty()) cleanTitle else "$prefixTitle$cleanBody"
    if (combinedText.isBlank()) {
      return PaginatedDocument(listOf("(Пустая страница)"), encoding)
    }

    val rawChunks = splitWithoutBreakingWords(combinedText, contentBudget, encoding)
    val total = rawChunks.size.coerceAtLeast(1)
    val formattedPages = rawChunks.mapIndexed { index, chunk ->
      val pageNum = index + 1
      if (total == 1) {
        "$chunk\nСтр. 1/1 | $footerHint"
      } else {
        "$chunk\nСтр. $pageNum/$total | $footerHint"
      }
    }
    return PaginatedDocument(formattedPages, encoding)
  }

  /**
   * Layer 2 (Physical segmentation): splits an arbitrary text into physical SMS segments
   * respecting GSM-7 (160/153) or UCS-2 (70/67) without breaking words whenever possible.
   */
  fun splitIntoPhysicalSegments(text: String): List<String> {
    val info = SmsCodec.measure(text)
    if (info.segmentCount <= 1) return listOf(text)
    return splitWithoutBreakingWords(text, info.concatLimit, info.encoding)
  }

  internal fun splitWithoutBreakingWords(
    text: String,
    maxUnits: Int,
    encoding: SmsEncoding,
  ): List<String> {
    if (text.isEmpty()) return listOf("")
    val result = mutableListOf<String>()
    val paragraphs = text.split("\n")
    val current = StringBuilder()

    fun flushCurrent() {
      val trimmed = current.toString().trimEnd()
      if (trimmed.isNotEmpty()) {
        result.add(trimmed)
      }
      current.clear()
    }

    for ((pIdx, paragraph) in paragraphs.withIndex()) {
      val trimmedPara = paragraph.trim()
      if (trimmedPara.isEmpty()) {
        if (current.isNotEmpty() && unitLength("$current\n", encoding) <= maxUnits) {
          current.append('\n')
        }
        continue
      }

      val words = trimmedPara.split(Regex("\\s+"))
      for (word in words) {
        val wordUnits = unitLength(word, encoding)
        if (wordUnits > maxUnits) {
          // Single ultra-long token (like a long URL): split cleanly at character boundary
          flushCurrent()
          var start = 0
          while (start < word.length) {
            var end = start
            var accUnits = 0
            while (end < word.length) {
              val charUnits = unitLength(word[end].toString(), encoding)
              if (accUnits + charUnits > maxUnits) break
              accUnits += charUnits
              end++
            }
            if (end == start) end = start + 1
            result.add(word.substring(start, end))
            start = end
          }
          continue
        }

        val separator = if (current.isEmpty()) "" else if (current.endsWith("\n")) "" else " "
        val candidateUnits = unitLength(current.toString(), encoding) +
          unitLength(separator, encoding) + wordUnits

        if (candidateUnits <= maxUnits) {
          current.append(separator).append(word)
        } else {
          flushCurrent()
          current.append(word)
        }
      }

      if (pIdx < paragraphs.lastIndex && current.isNotEmpty()) {
        if (unitLength("$current\n", encoding) <= maxUnits) {
          current.append('\n')
        } else {
          flushCurrent()
        }
      }
    }
    flushCurrent()
    return if (result.isEmpty()) listOf("") else result
  }

  private fun unitLength(text: String, encoding: SmsEncoding): Int {
    return if (encoding == SmsEncoding.GSM_7) SmsCodec.septetLength(text) else text.length
  }
}
