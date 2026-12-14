package com.example.domain.usecase

import com.example.domain.model.WebHistoryEntry
import com.example.domain.model.WebSessionState
import com.example.domain.protocol.SmsPaginator
import com.example.domain.repository.ConfigRepository
import com.example.domain.repository.HtmlContentExtractor
import com.example.domain.repository.HttpFetchOutcome
import com.example.domain.repository.HttpFetcher
import com.example.domain.repository.WebSessionRepository
import com.example.domain.security.SsrfCheckResult
import com.example.domain.security.SsrfValidator
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

class InternetEngine(
  private val ssrfValidator: SsrfValidator,
  private val httpFetcher: HttpFetcher,
  private val htmlExtractor: HtmlContentExtractor,
  private val webSessionRepository: WebSessionRepository,
  private val configRepository: ConfigRepository,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) {
  private val activeJobs = ConcurrentHashMap<Long, Job>()

  suspend fun openUrl(userId: Long, rawUrl: String, pushToHistory: Boolean = true): String {
    val ssrfResult = ssrfValidator.normalizeAndValidate(rawUrl)
    if (ssrfResult is SsrfCheckResult.Blocked) {
      return "WEB ERROR: ${ssrfResult.reason}"
    }
    val validatedUrl = (ssrfResult as SsrfCheckResult.Allowed).normalizedUrl
    val config = configRepository.getConfig()

    currentCoroutineContext()[Job]?.let { activeJobs[userId] = it }
    val outcome = try {
      httpFetcher.fetchHtml(
        url = validatedUrl,
        connectTimeoutSec = config.httpConnectTimeoutSec,
        readTimeoutSec = config.httpReadTimeoutSec,
      )
    } catch (cancel: CancellationException) {
      return "WEB STOP: Загрузка страницы остановлена."
    } finally {
      activeJobs.remove(userId)
    }

    return when (outcome) {
      is HttpFetchOutcome.Failure -> "WEB ERROR: ${outcome.message}"
      is HttpFetchOutcome.Success -> {
        // Re-check final redirect target against SSRF Guard
        val finalCheck = ssrfValidator.normalizeAndValidate(outcome.finalUrl)
        if (finalCheck is SsrfCheckResult.Blocked) {
          return "WEB ERROR: ${finalCheck.reason}"
        }
        val extracted = htmlExtractor.extract(outcome.finalUrl, outcome.html)
        val paginated = SmsPaginator.paginateDocument(
          title = extracted.title,
          body = extracted.bodyText,
          maxSegmentsPerPage = config.maxLogicalPageSegments,
          footerHint = "WEB NEXT — далее | WEB LINKS — ссылки",
        )

        val existing = webSessionRepository.getSession(userId)
        val newHistory = if (pushToHistory) {
          val base = existing?.historyStack.orEmpty()
          val truncated = if (existing != null && existing.historyCursor >= 0 && existing.historyCursor < base.lastIndex) {
            base.take(existing.historyCursor + 1)
          } else {
            base
          }
          val entry = WebHistoryEntry(
            userId = userId,
            url = extracted.finalUrl,
            title = extracted.title.ifBlank { extracted.finalUrl },
            visitedAt = nowProvider(),
          )
          webSessionRepository.addHistoryEntry(entry)
          truncated + entry
        } else {
          existing?.historyStack.orEmpty()
        }

        val cursor = if (pushToHistory) newHistory.lastIndex else (existing?.historyCursor ?: 0)
        val session = WebSessionState(
          userId = userId,
          currentUrl = extracted.finalUrl,
          pageTitle = extracted.title,
          currentPage = 1,
          totalPages = paginated.logicalPages.size.coerceAtLeast(1),
          cachedPages = paginated.logicalPages,
          links = extracted.links,
          historyStack = newHistory,
          historyCursor = cursor,
        )
        webSessionRepository.saveSession(session)
        paginated.logicalPages.firstOrNull() ?: "(Пустая страница)"
      }
    }
  }

  suspend fun nextPage(userId: Long): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: Нет открытой страницы. Используйте WEB OPEN <URL>."
    if (session.currentPage >= session.totalPages) {
      return "WEB INFO: Вы на последней странице (${session.totalPages}/${session.totalPages})."
    }
    val nextIndex = session.currentPage + 1
    webSessionRepository.saveSession(session.copy(currentPage = nextIndex))
    return session.cachedPages.getOrNull(nextIndex - 1)
      ?: "WEB ERROR: Страница не найдена."
  }

  suspend fun prevPage(userId: Long): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: Нет открытой страницы. Используйте WEB OPEN <URL>."
    if (session.currentPage <= 1) {
      return "WEB INFO: Вы уже на 1-й странице."
    }
    val prevIndex = session.currentPage - 1
    webSessionRepository.saveSession(session.copy(currentPage = prevIndex))
    return session.cachedPages.getOrNull(prevIndex - 1)
      ?: "WEB ERROR: Страница не найдена."
  }

  suspend fun listLinks(userId: Long): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: Нет открытой страницы."
    if (session.links.isEmpty()) {
      return "WEB LINKS: На текущей странице ссылки не найдены."
    }
    val preview = session.links.take(15).joinToString("\n") { link ->
      "${link.index}. ${link.label.take(36)}"
    }
    return "Ссылки (${session.links.size}):\n$preview\nКоманда: WEB LINK <N>"
  }

  suspend fun followLink(userId: Long, index: Int): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: Нет открытой страницы."
    val target = session.links.firstOrNull { it.index == index }
      ?: return "WEB ERROR: Ссылка #$index не найдена."
    return openUrl(userId, target.url, pushToHistory = true)
  }

  suspend fun back(userId: Long): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: История пуста."
    if (session.historyCursor <= 0 || session.historyStack.isEmpty()) {
      return "WEB INFO: Начало истории навигации."
    }
    val newCursor = session.historyCursor - 1
    val target = session.historyStack[newCursor]
    webSessionRepository.saveSession(session.copy(historyCursor = newCursor))
    return openUrl(userId, target.url, pushToHistory = false)
  }

  suspend fun forward(userId: Long): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: История пуста."
    if (session.historyCursor >= session.historyStack.lastIndex || session.historyStack.isEmpty()) {
      return "WEB INFO: Конец истории навигации."
    }
    val newCursor = session.historyCursor + 1
    val target = session.historyStack[newCursor]
    webSessionRepository.saveSession(session.copy(historyCursor = newCursor))
    return openUrl(userId, target.url, pushToHistory = false)
  }

  suspend fun refresh(userId: Long): String {
    val session = webSessionRepository.getSession(userId)
      ?: return "WEB ERROR: Нет открытой страницы для обновления."
    if (session.currentUrl.isBlank()) return "WEB ERROR: Нет активного URL."
    return openUrl(userId, session.currentUrl, pushToHistory = false)
  }

  suspend fun home(userId: Long): String {
    val config = configRepository.getConfig()
    return openUrl(userId, config.defaultHomeUrl, pushToHistory = true)
  }

  fun stop(userId: Long): String {
    val job = activeJobs.remove(userId)
    return if (job != null && job.isActive) {
      job.cancel()
      "WEB STOP: Загрузка прервана."
    } else {
      "WEB STOP: Нет активной загрузки."
    }
  }
}
