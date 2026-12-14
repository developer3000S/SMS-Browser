package com.example.integrations

import com.example.integrations.http.JsoupHtmlContentExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsoupHtmlExtractorTest {
  @Test
  fun `extracts clean article text and numbered links while stripping scripts and nav`() {
    val html = """
      <html>
        <head>
          <title>Погода и новости</title>
          <style>body { color: red; }</style>
          <script>alert('xss');</script>
        </head>
        <body>
          <nav><a href="/menu">Меню</a></nav>
          <article>
            <h1>Заголовок статьи</h1>
            <p>Основной полезный текст для абонента без интернета.</p>
            <a href="/details/42">Подробнее</a>
          </article>
          <footer>Копирайт 2026</footer>
        </body>
      </html>
    """.trimIndent()

    val extractor = JsoupHtmlContentExtractor()
    val page = extractor.extract("https://example.org/news", html)

    assertEquals("Погода и новости", page.title)
    assertTrue(page.bodyText.contains("Основной полезный текст"))
    assertFalse(page.bodyText.contains("alert("))
    assertFalse(page.bodyText.contains("Копирайт"))
    assertEquals(1, page.links.size)
    assertEquals("https://example.org/details/42", page.links.first().url)
  }
}
