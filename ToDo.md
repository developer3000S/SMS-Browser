# План реализации платформы «SMS Browser» (Server v1.0 & Client App)

Документ отражает поэтапную реализацию технического задания **«SMS Browser Platform (v1.0)»** с верификацией каждого этапа сборкой и автоматизированными тестами.

> **Режим прямого SMS-шлюза (Direct APK):** В серверном модуле (`:app` / `:service`) реализован прямой фоновый приём входящих PDU через `SmsIncomingReceiver` (`android.provider.Telephony.SMS_RECEIVED`) и сегментированная отправка через `DirectSmsTransport` (`SmsManager` с отслеживанием `SENT`/`DELIVERED` через `PendingIntent`), а также runtime-запрос разрешений `RECEIVE_SMS` / `SEND_SMS` / `READ_SMS` для прямой установки APK.

---

## Этап 1. Android Server Core (Каркас Clean Architecture, БД, команды, базовый Admin UI)
- [x] Настройка многомодульной структуры (`:domain`, `:core`, `:integrations`, `:data`, `:service`, `:client-ui`, `:client`, `:app`).
- [x] Чистый Kotlin-модуль `:domain` без зависимостей от `android.*` (модели, интерфейсы репозиториев, use-cases, парсер команд `WEB`/`TG`/`SYS`/`HELP`).
- [x] Проектирование и реализация Room SQLite БД (`:core`) со всеми 10 таблицами (`users`, `invites`, `user_services`, `telegram_accounts`, `telegram_subscriptions`, `web_sessions`, `web_history`, `sms_messages`, `sms_queue`, `audit_log`) и индексацией по `user_id`, `status`, `created_at`.
- [x] Система регистрации по одноразовым инвайт-кодам (`SYS REG <CODE>`, срок жизни 24ч, опциональная привязка к E.164) и диспетчер команд (`CommandProcessorUseCase`).
- [x] Базовый Admin UI на Jetpack Compose (Material 3) с навигацией по 5 экранам: Dashboard, Users, SMS Monitor, Telegram Manager, Settings.
- [x] **Проверка этапа 1:** Пройдена (`:domain:test` — QA-01 и тесты парсера команд).

## Этап 2. Internet Engine (OkHttp + Jsoup + SSRF Guard + Пагинация)
- [x] HTTP-клиент на OkHttp (HTTP/1.1 и HTTP/2, таймауты 10с/15с, лимит тела 2 МБ).
- [x] `SsrfValidator` — строгая проверка схемы (`http`/`https`), блокировка loopback (`127.0.0.0/8`, `::1`), частных подсетей (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) и link-local (`169.254.0.0/16`, `fe80::/10`) до запроса и после каждого HTTP 301/302 редиректа (DNS-резолвинг).
- [x] Очистка DOM-дерева на Jsoup (`<script>`, `<style>`, `<nav>`, `<footer>`, баннеры) и извлечение заголовка, основного текста и нумерованных ссылок.
- [x] Изолированные сессии `web_sessions` + стек истории `web_history` (`WEB OPEN`, `WEB NEXT`, `WEB PREV`, `WEB LINKS`, `WEB LINK <N>`, `WEB BACK`, `WEB FORWARD`, `WEB REFRESH`, `WEB HOME`, `WEB STOP`).
- [x] **Проверка этапа 2:** Пройдена (`:domain:test` — QA-03, `:integrations:testDebugUnitTest` — `JsoupHtmlExtractorTest`).

## Этап 3. Telegram Engine (Изолированные сессии TDLib, авторизация, подписки и фильтры)
- [x] Интерфейс `TdClientGateway` и менеджер изолированных сессий `IsolatedTdLibSessionManager` (отдельная директория `filesDir/tdlib/<userId>/` и ключ БД на каждого пользователя без смешивания сессий).
- [x] Защищённый мастер авторизации (Phone -> Code -> 2FA Password) в Admin UI и через REST/IPC-контракт без передачи секретов по открытым SMS.
- [x] Команды `TG STATUS`, `TG CHATS`, `TG GROUPS`, `TG CHANNELS`, `TG READ <ID>`, `TG SUB <ID>`, `TG UNSUB <ID>`, `TG MORE`, `TG SKIP`.
- [x] Фильтрация входящих обновлений `UpdateNewMessage` (режимы: Все сообщения / Упоминания и ответы / Ключевые слова; исключение собственных сообщений и медиабезтекстовых постов).
- [x] **Проверка этапа 3:** Пройдена (`:domain:test` — QA-02 изоляция аккаунтов и фильтрация).

## Этап 4. SMS Protocol & Queue (Кодировки GSM-7/UCS-2, сегментация, приоритетная очередь)
- [x] Анализатор кодировок `SmsCodec` (GSM-7: 160/153, UCS-2: 70/67) и двухуровневая пагинация `SmsPaginator` без обрыва слов с компактным колонтитулом навигации.
- [x] Сборщик входящих составных SMS `MultipartSmsAssembler` по связке `(sender, referenceNumber)` с таймаутом 30 секунд и дедупликацией по хэшу `(sender + timestamp + body)`.
- [x] Персистентная приоритетная очередь `sms_queue` с 4 уровнями приоритета (`P1`–`P4`), трекингом статусов (`PENDING`, `SENT`, `DELIVERED`, `FAILED`) и экспоненциальными ретраями (до 3 попыток).
- [x] **Проверка этапа 4:** Пройдена (`:domain:test` — QA-04 кириллическая пагинация, QA-06 склейка multipart-SMS, тесты ретраев очереди).

## Этап 5. Security & Recovery (Keystore, PIN, Rate Limiter, Foreground Service, Backup)
- [x] Аппаратное шифрование ключей сессий TDLib и резервных копий через Android Keystore (`AES/GCM/NoPadding`).
- [x] Защита Admin UI PIN-кодом (солёный SHA-256) / биометрией и `FLAG_SECURE` от утечки скриншотов в Recents; запрет логирования токенов/кодов/личных сообщений в Logcat.
- [x] `QuotaGuard`: суточные лимиты SMS на пользователя, лимиты WEB-запросов, часовые лимиты TG-уведомлений и глобальный Circuit Breaker.
- [x] `ServerForegroundService` (`foregroundServiceType="dataSync"`), `BootRecoveryReceiver` (`BOOT_COMPLETED`) и `WorkManager` (`QueueRecoveryWorker`) для восстановления очереди (QA-05).
- [x] Экспорт/импорт зашифрованной резервной копии БД через Android SAF (`CreateDocument` / `OpenDocument`).
- [x] **Проверка этапа 5:** Пройдена (`:app:testDebugUnitTest` — Robolectric-тест `ServerRecoveryRobolectricTest` QA-05).

## Этап 6. Сборка, приёмочные сценарии (QA-01 — QA-06) и полировка Server UI
- [x] Прогон полного набора модульных и Robolectric-тестов (QA-01..QA-06).
- [x] Кастомная адаптивная иконка запуска, локальные шрифты (`Space Grotesk`, `Plus Jakarta Sans`, `JetBrains Mono`), тема Material 3.
- [x] Встроенный режим «Client App Preview» и симулятор SMS-шлюза в Admin UI для комплексной проверки связки Server <-> Client.

## Этап 7. Client Mobile App (`:client-ui` и `:client`)
- [x] Визуальный конструктор SMS-команд (`WEB OPEN`, `TG SUB`, `SYS STATUS`, `SYS REG` и др.) с живым счётчиком сегментов GSM-7 / UCS-2.
- [x] Ридер многостраничных ответов со склейкой сегментов, просмотром извлечённых ссылок и кликабельным переходом (`WEB LINK <N>`).
- [x] Безопасная привязка Telegram (ввод телефона, кода и 2FA-пароля по защищённому REST/IPC-каналу с сервером).
- [x] Визуальный конструктор подписок Telegram, фильтров (ключевые слова, упоминания) и расписания тихих часов.
- [x] Отправка команд через системное SMS-приложение (`Intent.ACTION_SENDTO` `smsto:`) и прямой локальный REST/IPC-клиент (`HttpIpcClientTransport`).
- [x] **Проверка этапа 7:** Пройдена (успешная компиляция всех 8 модулей через `compile_applet` и прохождение всех unit/Robolectric тестов).
