# SMS Browser Platform (v1.0)

Многомодульная Android-платформа (**Сервер** + **Клиентское приложение**) на **Kotlin** и **Jetpack Compose (Material 3)** для доступа к веб-страницам и Telegram через SMS-шлюз с двухуровневой пагинацией, изоляцией пользовательских сессий и локальным REST/IPC-каналом.

---

## Возможности

### Сервер (`:app`)
- **Прямой SMS-шлюз (Direct APK):** фоновый приём входящих PDU через `SMS_RECEIVED` (`SmsIncomingReceiver`) и сегментированная отправка через `SmsManager` (`DirectSmsTransport`) с отслеживанием статусов `SENT` / `DELIVERED`.
- **Internet Engine:** загрузка страниц через OkHttp + очистка DOM с помощью Jsoup, извлечение текста и нумерованных ссылок, изолированные веб-сессии и история навигации.
- **Telegram Engine:** изолированные сессии TDLib для каждого пользователя (`filesDir/tdlib/user_<id>/`), авторизация Phone -> Code -> 2FA через защищённый канал (без передачи секретов в открытых SMS), подписки и фильтрация входящих сообщений (все / упоминания и ответы / ключевые слова).
- **SMS-протокол и очередь:** автоматический выбор кодировки GSM-7 (160/153) и UCS-2 (70/67), пагинация без разрыва слов, склейка входящих multipart-SMS с дедупликацией и персистентная приоритетная очередь (`P1`–`P4`) с экспоненциальными ретраями.
- **Админ-консоль (5 экранов):** Dashboard, управление пользователями и одноразовыми инвайтами, SMS Monitor с симулятором входящих команд, Telegram Manager, настройки + журнал аудита + встроенный режим **«Открыть Client App»** для проверки связки в одном устройстве.

### Клиент (`:client` и `:client-ui`)
- **Браузер и конструктор команд:** визуальный выбор команд (`WEB OPEN`, `WEB NEXT/PREV`, `TG SUB`, `SYS REG/STATUS` и др.) со счётчиком сегментов GSM-7 / UCS-2.
- **Ридер ответов:** склейка многостраничных ответов, просмотр извлечённых ссылок и быстрый переход по `WEB LINK <N>`.
- **Telegram и фильтры:** настройка подписок, ключевых слов, режима упоминаний и расписания «тихих часов».
- **Два транспорта:** отправка команд через SMS (`SmsManager` / системный `Intent.ACTION_SENDTO`) или напрямую по локальному аутентифицированному REST/IPC-каналу (`127.0.0.1:8765`).

---

## Архитектура и модули

| Модуль | Назначение |
| --- | --- |
| `:domain` | Чистый Kotlin (без `android.*`): доменные модели, парсер команд, кодек GSM-7/UCS-2, пагинатор, сборщик multipart-SMS, `SsrfValidator`, `QuotaGuard`, use-cases |
| `:core` | Room SQLite БД (10 таблиц), Android Keystore (`AES/GCM/NoPadding`), солёный SHA-256 PIN, DataStore-настройки, телеметрия |
| `:integrations` | `SsrfGuardedOkHttpFetcher` + `JsoupHtmlContentExtractor`, `IsolatedTdLibSessionManager`, встроенный локальный сервер `LocalIpcHttpServer` |
| `:data` | Реализации репозиториев Room и экспорт/импорт зашифрованных резервных копий через Android SAF |
| `:service` | `DirectSmsTransport`, `SmsIncomingReceiver`, `CompliantSmsGateway`, `ServerForegroundService` (`dataSync`), `BootRecoveryReceiver` + `QueueRecoveryWorker` |
| `:client-ui` | Общий UI и `ClientViewModel` клиентского приложения (используется и в `:client`, и во встроенном Preview внутри `:app`) |
| `:client` | Отдельное клиентское Android-приложение (`applicationId`: `com.aistudio.smsbrowser.client.rxkmpq`) |
| `:app` | Основное серверное Android-приложение (`applicationId`: `com.aistudio.smsbrowser.server.kxmpzq`) |

---

## Поддерживаемые SMS-команды

- **Система:** `HELP`, `SYS HELP`, `SYS STATUS`, `SYS REG <INVITE_CODE>`
- **Веб-навигация:** `WEB OPEN <URL>`, `WEB NEXT`, `WEB PREV`, `WEB LINKS`, `WEB LINK <N>`, `WEB BACK`, `WEB FORWARD`, `WEB REFRESH`, `WEB HOME`, `WEB STOP`
- **Telegram:** `TG STATUS`, `TG CHATS`, `TG GROUPS`, `TG CHANNELS`, `TG READ <ID>`, `TG SUB <ID>`, `TG UNSUB <ID>`, `TG MORE`, `TG SKIP`

---

## Безопасность и надёжность

- **SSRF Guard:** проверка схемы (`http`/`https`), DNS-резолвинг и блокировка loopback (`127.0.0.0/8`, `::1`), приватных (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) и link-local (`169.254.0.0/16`, `fe80::/10`) адресов до запроса и после каждого редиректа.
- **Защита админ-консоли:** PIN-код (по умолчанию `1234`) и биометрия, а также `FLAG_SECURE` на физических устройствах (в эмуляторе автоматически отключается для корректного отображения Preview).
- **Квоты и отказоустойчивость:** `QuotaGuard` (суточные/часовые лимиты и глобальный Circuit Breaker), `WakeLock` + `ForegroundService` и автоматическое восстановление очереди после перезагрузки.

> **Важно (Direct APK):** Приложение использует разрешения `RECEIVE_SMS`, `SEND_SMS`, `READ_SMS` и `READ_PHONE_STATE` для прямой установки APK на телефон (sideloading) и не предназначено для публикации в Google Play без замены транспорта.

---

## Сборка и тестирование

### Требования
- JDK 17+ и Android SDK (compileSdk 36, minSdk 24, targetSdk 36)

### Сборка APK для установки на телефон
Скрипт `build.sh` собирает оба приложения (`:app` и `:client`) и копирует файлы в каталог `dist/`:

```bash
# Debug APK (подписаны debug-ключом, готовы к установке)
./build.sh
```

Результаты сборки:
- `dist/sms-browser-server-debug.apk`
- `dist/sms-browser-client-debug.apk`

Для release-сборки передайте параметры хранилища ключей:
```bash
KEYSTORE_PATH=/path/to/upload.jks STORE_PASSWORD=... KEY_PASSWORD=... ./build.sh release
```

Установка на устройства через ADB:
```bash
adb install -r dist/sms-browser-server-debug.apk
adb install -r dist/sms-browser-client-debug.apk
```

### Запуск тестов
```bash
./gradlew :domain:test :integrations:testDebugUnitTest :app:testDebugUnitTest
```

### Быстрый старт в Preview
1. Запустите серверное приложение (`:app`).
2. Введите PIN-код администратора по умолчанию: **`1234`**.
3. На экране **Dashboard** можно управлять службой шлюза или нажать **«Открыть Client App»** для тестирования клиентского интерфейса.

---

## Дополнительно

- Поэтапный журнал реализации и проверки задач: [`ToDo.md`](ToDo.md)
- Скрипт отправки изменений в GitHub (`main`): `./update.sh "Описание изменений"`
