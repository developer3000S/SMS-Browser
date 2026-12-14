package com.example.integrations.http

import com.example.domain.model.ExtractedWebPage
import com.example.domain.model.WebLinkItem
import com.example.domain.repository.HtmlContentExtractor
import com.example.domain.repository.HttpFetchOutcome
import com.example.domain.repository.HttpFetcher
import com.example.domain.security.SsrfCheckResult
import com.example.domain.security.SsrfValidator
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.jsoup.Jsoup

class SsrfGuardedOkHttpFetcher(
  private val ssrfValidator: SsrfValidator,
  private val maxBodyBytes: Long = 2L * 1024L * 1024L, // 2 MB limit per TZ 4.2
) : HttpFetcher {

  private val guardedDns = object : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
      val addresses = Dns.SYSTEM.lookup(hostname)
      for (addr in addresses) {
        val check = ssrfValidator.validateResolvedAddress(addr)
        if (check is SsrfCheckResult.Blocked) {
          throw IOException(check.reason)
        }
      }
      return addresses
    }
  }

  private val redirectGuardInterceptor = Interceptor { chain ->
    val request = chain.request()
    val urlCheck = ssrfValidator.normalizeAndValidate(request.url.toString())
    if (urlCheck is SsrfCheckResult.Blocked) {
      throw IOException(urlCheck.reason)
    }
    val connection = chain.connection()
    val remoteAddr: InetAddress? = connection?.socket()?.inetAddress
    if (remoteAddr != null) {
      val addrCheck = ssrfValidator.validateResolvedAddress(remoteAddr)
      if (addrCheck is SsrfCheckResult.Blocked) {
        throw IOException(addrCheck.reason)
      }
    }
    chain.proceed(request)
  }

  override suspend fun fetchHtml(
    url: String,
    connectTimeoutSec: Int,
    readTimeoutSec: Int,
  ): HttpFetchOutcome = withContext(Dispatchers.IO) {
    val preCheck = ssrfValidator.normalizeAndValidate(url)
    if (preCheck is SsrfCheckResult.Blocked) {
      return@withContext HttpFetchOutcome.Failure(preCheck.reason)
    }
    val normalizedUrl = (preCheck as SsrfCheckResult.Allowed).normalizedUrl

    val client = OkHttpClient.Builder()
      .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
      .connectTimeout(connectTimeoutSec.toLong(), TimeUnit.SECONDS)
      .readTimeout(readTimeoutSec.toLong(), TimeUnit.SECONDS)
      .followRedirects(true)
      .followSslRedirects(true)
      .dns(guardedDns)
      .addNetworkInterceptor(redirectGuardInterceptor)
      .build()

    val request = Request.Builder()
      .url(normalizedUrl)
      .header("User-Agent", "SMSBrowserBot/1.0 (+text-mode)")
      .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9")
      .build()

    try {
      client.newCall(request).execute().use { response ->
        if (!response.isSuccessful) {
          return@withContext HttpFetchOutcome.Failure("HTTP ${response.code} ${response.message}")
        }
        val body = response.body ?: return@withContext HttpFetchOutcome.Failure("Пустой ответ сервера")
        val contentLength = body.contentLength()
        if (contentLength > maxBodyBytes) {
          return@withContext HttpFetchOutcome.Failure("Размер страницы превышает лимит 2 МБ")
        }
        val source = body.source()
        source.request(maxBodyBytes + 1)
        val buffer = source.buffer
        val bytesToRead = minOf(buffer.size, maxBodyBytes)
        val html = buffer.clone().readString(bytesToRead, Charsets.UTF_8)
        HttpFetchOutcome.Success(finalUrl = response.request.url.toString(), html = html)
      }
    } catch (e: Exception) {
      HttpFetchOutcome.Failure(e.message ?: "Ошибка сети при загрузке страницы")
    }
  }
}

class JsoupHtmlContentExtractor : HtmlContentExtractor {
  override fun extract(finalUrl: String, html: String): ExtractedWebPage {
    val doc = Jsoup.parse(html, finalUrl)
    val title = doc.title().trim().ifEmpty { finalUrl }

    // Remove scripts, styles, navigation, footer, ads and decorative noise
    doc.select(
      "script, style, noscript, iframe, svg, canvas, nav, footer, header, aside, " +
        ".ad, .ads, .advertisement, .banner, .cookie, [role=banner], [role=navigation], [aria-hidden=true]",
    ).remove()

    val contentRoot = doc.selectFirst("article")
      ?: doc.selectFirst("main")
      ?: doc.body()

    val paragraphs = mutableListOf<String>()
    if (contentRoot != null) {
      val blocks = contentRoot.select("h1, h2, h3, p, li, blockquote")
      if (blocks.isNotEmpty()) {
        for (el in blocks) {
          val text = el.text().trim()
          if (text.length >= 2 && (paragraphs.lastOrNull() != text)) {
            paragraphs.add(text)
          }
        }
      } else {
        val fallback = contentRoot.text().trim()
        if (fallback.isNotEmpty()) paragraphs.add(fallback)
      }
    }

    val links = mutableListOf<WebLinkItem>()
    val seenUrls = HashSet<String>()
    val anchors = (contentRoot ?: doc).select("a[href]")
    for (a in anchors) {
      val absUrl = a.absUrl("href").trim()
      if (!absUrl.startsWith("http://") && !absUrl.startsWith("https://")) continue
      if (!seenUrls.add(absUrl)) continue
      val label = a.text().trim().ifEmpty { absUrl }
      links.add(WebLinkItem(index = links.size + 1, label = label, url = absUrl))
      if (links.size >= 30) break
    }

    return ExtractedWebPage(
      finalUrl = finalUrl,
      title = title,
      bodyText = paragraphs.joinToString("\n\n").ifBlank { doc.text().trim() },
      links = links,
    )
  }
}
