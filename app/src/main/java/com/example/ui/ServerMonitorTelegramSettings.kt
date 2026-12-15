package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.domain.model.AuditLogEntry
import com.example.domain.model.ServerConfig
import com.example.domain.model.SmsMessageRecord
import com.example.domain.model.SmsQueueItem
import com.example.domain.model.TelegramAccountSession
import com.example.domain.model.UserWithPermissions
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ServerMonitorScreen(
  messages: List<SmsMessageRecord>,
  queue: List<SmsQueueItem>,
  onSimulateInbound: (String, String, Boolean) -> Unit,
  onDispatchQueueNow: () -> Unit,
) {
  var senderDraft by remember { mutableStateOf("+79991234567") }
  var bodyDraft by remember { mutableStateOf("WEB OPEN https://example.org") }
  var multipartMode by remember { mutableStateOf(false) }
  val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Эмулятор входящего SMS-шлюза", style = MaterialTheme.typography.titleMedium)
          OutlinedTextField(
            value = senderDraft,
            onValueChange = { senderDraft = it },
            label = { Text("Номер отправителя (E.164)") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("monitor_sender_input"),
          )
          OutlinedTextField(
            value = bodyDraft,
            onValueChange = { bodyDraft = it },
            label = { Text("Текст команды (SYS REG / WEB OPEN / TG CHATS)") },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("monitor_body_input"),
          )
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = multipartMode, onCheckedChange = { multipartMode = it })
            Text("Симулировать multipart PDU (2 сегмента)", style = MaterialTheme.typography.bodySmall)
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { onSimulateInbound(senderDraft, bodyDraft, multipartMode) },
              modifier = Modifier
                .weight(1f)
                .testTag("monitor_inject_sms_button"),
            ) {
              Text("Принять SMS")
            }
            OutlinedButton(onClick = onDispatchQueueNow) {
              Text("Отправить очередь")
            }
          }
        }
      }
    }

    item {
      Text("Очередь отправки sms_queue (${queue.size})", style = MaterialTheme.typography.titleMedium)
    }
    items(queue.take(15), key = { "q_${it.id}" }) { q ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(12.dp),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
              "${q.priority.name} • ${q.status.name} • retry=${q.retryCount}",
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.secondary,
            )
            Text(q.phoneE164, style = MaterialTheme.typography.labelSmall)
          }
          Text(q.payload, style = MaterialTheme.typography.bodySmall, maxLines = 3)
          if (!q.lastError.isNullOrBlank()) {
            Text("Ошибка: ${q.lastError}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
          }
        }
      }
    }

    item {
      Text("Лента трафика sms_messages (${messages.size})", style = MaterialTheme.typography.titleMedium)
    }
    items(messages.take(30), key = { "m_${it.id}" }) { m ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(12.dp),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
              "${m.direction.name} • ${m.phoneE164} • ${m.segmentsCount} сегм. • ${m.status.name}",
              style = MaterialTheme.typography.labelSmall,
              fontFamily = FontFamily.Monospace,
            )
            Text(fmt.format(Date(m.timestamp)), style = MaterialTheme.typography.labelSmall)
          }
          Text(m.body, style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}

@Composable
fun ServerTelegramManagerScreen(
  users: List<UserWithPermissions>,
  accounts: List<TelegramAccountSession>,
  onStartAuth: (Long, String) -> Unit,
  onSubmitCode: (Long, String) -> Unit,
  onSubmitPassword: (Long, String) -> Unit,
  onReconnect: (Long) -> Unit,
  onReset: (Long) -> Unit,
  onInjectTestMessage: (Long, Long, String) -> Unit,
) {
  var selectedUserId by remember(users) { mutableStateOf(users.firstOrNull()?.user?.id ?: 0L) }
  var tgPhone by remember { mutableStateOf("+79991234567") }
  var tgCode by remember { mutableStateOf("") }
  var tgPassword by remember { mutableStateOf("") }
  var testMsgText by remember { mutableStateOf("Срочное сообщение от канала") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Мастер безопасной авторизации TDLib", style = MaterialTheme.typography.titleMedium)
          if (users.isEmpty()) {
            Text("Сначала зарегистрируйте хотя бы одного абонента во вкладке «Абоненты».", style = MaterialTheme.typography.bodySmall)
          } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              users.take(4).forEach { u ->
                FilterChip(
                  selected = selectedUserId == u.user.id,
                  onClick = {
                    selectedUserId = u.user.id
                    tgPhone = u.user.phoneE164
                  },
                  label = { Text(u.user.phoneE164) },
                )
              }
            }
            OutlinedTextField(
              value = tgPhone,
              onValueChange = { tgPhone = it },
              label = { Text("Телефон Telegram E.164") },
              modifier = Modifier.fillMaxWidth(),
            )
            Button(
              onClick = { if (selectedUserId > 0L) onStartAuth(selectedUserId, tgPhone) },
              modifier = Modifier
                .fillMaxWidth()
                .testTag("tg_admin_start_auth_button"),
            ) {
              Text("1. Инициализировать изолированную сессию TDLib")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              OutlinedTextField(
                value = tgCode,
                onValueChange = { tgCode = it },
                label = { Text("Код (напр. 12345)") },
                modifier = Modifier.weight(1f),
              )
              Button(onClick = { if (selectedUserId > 0L) onSubmitCode(selectedUserId, tgCode) }) {
                Text("Код")
              }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              OutlinedTextField(
                value = tgPassword,
                onValueChange = { tgPassword = it },
                label = { Text("2FA Пароль (если требуется)") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.weight(1f),
              )
              Button(onClick = { if (selectedUserId > 0L) onSubmitPassword(selectedUserId, tgPassword) }) {
                Text("2FA")
              }
            }
          }
        }
      }
    }

    item {
      Text("Подключённые TDLib-сессии (${accounts.size})", style = MaterialTheme.typography.titleMedium)
    }

    items(accounts, key = { it.userId }) { acc ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(14.dp),
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            "User #${acc.userId} • ${acc.authState.name} (${acc.phoneHint ?: "no phone"})",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            "Изолированный путь: ${acc.sessionDir}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onReconnect(acc.userId) }) { Text("Переподключить") }
            TextButton(onClick = { onReset(acc.userId) }) { Text("Сбросить сессию") }
          }
          OutlinedTextField(
            value = testMsgText,
            onValueChange = { testMsgText = it },
            label = { Text("Тест UpdateNewMessage (чат #${acc.userId * 10_000L + 1L})") },
            modifier = Modifier.fillMaxWidth(),
          )
          TextButton(
            onClick = { onInjectTestMessage(acc.userId, acc.userId * 10_000L + 1L, testMsgText) },
          ) {
            Text("Симулировать входящее сообщение TG")
          }
        }
      }
    }
  }
}

@Composable
fun ServerSettingsScreen(
  config: ServerConfig,
  auditLogs: List<AuditLogEntry>,
  ipcToken: String,
  onSaveConfig: (ServerConfig) -> Unit,
  onSaveIpcToken: (String) -> Unit,
  onRegenerateIpcToken: () -> Unit,
  onChangePin: (String) -> Unit,
  onExportBackupClick: () -> Unit,
  onImportBackupClick: () -> Unit,
  onLockNow: () -> Unit,
) {
  val context = LocalContext.current
  var dailySms by remember(config) { mutableStateOf(config.defaultDailySmsLimit.toString()) }
  var connectTimeout by remember(config) { mutableStateOf(config.httpConnectTimeoutSec.toString()) }
  var readTimeout by remember(config) { mutableStateOf(config.httpReadTimeoutSec.toString()) }
  var maxSegments by remember(config) { mutableStateOf(config.maxLogicalPageSegments.toString()) }
  var circuitMax by remember(config) { mutableStateOf(config.circuitBreakerMaxSmsPerMinute.toString()) }
  var homeUrl by remember(config) { mutableStateOf(config.defaultHomeUrl) }
  var ipcTokenDraft by remember(ipcToken) { mutableStateOf(ipcToken) }
  var newPinDraft by remember { mutableStateOf("") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Параметры шлюза и таймауты", style = MaterialTheme.typography.titleMedium)
          Text(
            "REST/IPC порт сервера: ${config.ipcPort}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
          )
          OutlinedTextField(
            value = ipcTokenDraft,
            onValueChange = { ipcTokenDraft = it },
            label = { Text("IPC Токен клиента") },
            singleLine = true,
            trailingIcon = {
              IconButton(
                onClick = {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                  cm?.setPrimaryClip(ClipData.newPlainText("IPC Token", ipcTokenDraft.ifBlank { ipcToken }))
                },
                modifier = Modifier.testTag("settings_copy_ipc_token_button"),
              ) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Копировать IPC токен")
              }
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("settings_ipc_token_input"),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { onSaveIpcToken(ipcTokenDraft) },
              modifier = Modifier
                .weight(1f)
                .testTag("settings_save_ipc_token_button"),
            ) {
              Text("Установить токен")
            }
            OutlinedButton(
              onClick = onRegenerateIpcToken,
              modifier = Modifier
                .weight(1f)
                .testTag("settings_regenerate_ipc_token_button"),
            ) {
              Text("Сгенерировать")
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = dailySms,
              onValueChange = { dailySms = it.filter(Char::isDigit) },
              label = { Text("SMS/сут") },
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = maxSegments,
              onValueChange = { maxSegments = it.filter(Char::isDigit) },
              label = { Text("Сегм./стр.") },
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = circuitMax,
              onValueChange = { circuitMax = it.filter(Char::isDigit) },
              label = { Text("CB/мин") },
              modifier = Modifier.weight(1f),
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
              value = connectTimeout,
              onValueChange = { connectTimeout = it.filter(Char::isDigit) },
              label = { Text("Connect (с)") },
              modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
              value = readTimeout,
              onValueChange = { readTimeout = it.filter(Char::isDigit) },
              label = { Text("Read (с)") },
              modifier = Modifier.weight(1f),
            )
          }
          OutlinedTextField(
            value = homeUrl,
            onValueChange = { homeUrl = it },
            label = { Text("Стартовый URL (WEB HOME)") },
            modifier = Modifier.fillMaxWidth(),
          )
          Button(
            onClick = {
              onSaveConfig(
                config.copy(
                  defaultDailySmsLimit = dailySms.toIntOrNull() ?: config.defaultDailySmsLimit,
                  httpConnectTimeoutSec = connectTimeout.toIntOrNull() ?: config.httpConnectTimeoutSec,
                  httpReadTimeoutSec = readTimeout.toIntOrNull() ?: config.httpReadTimeoutSec,
                  maxLogicalPageSegments = maxSegments.toIntOrNull() ?: config.maxLogicalPageSegments,
                  circuitBreakerMaxSmsPerMinute = circuitMax.toIntOrNull() ?: config.circuitBreakerMaxSmsPerMinute,
                  defaultHomeUrl = homeUrl,
                ),
              )
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("settings_save_config_button"),
          ) {
            Text("Сохранить параметры")
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Безопасность и резервное копирование", style = MaterialTheme.typography.titleMedium)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
              onClick = onExportBackupClick,
              modifier = Modifier.weight(1f),
            ) {
              Text("Экспорт (SAF)")
            }
            OutlinedButton(
              onClick = onImportBackupClick,
              modifier = Modifier.weight(1f),
            ) {
              Text("Импорт (SAF)")
            }
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = newPinDraft,
              onValueChange = { newPinDraft = it.filter(Char::isDigit).take(6) },
              label = { Text("Новый PIN (4–6 цифр)") },
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.weight(1f),
            )
            Button(onClick = {
              onChangePin(newPinDraft)
              newPinDraft = ""
            }) {
              Text("Сменить")
            }
          }
          OutlinedButton(onClick = onLockNow, modifier = Modifier.fillMaxWidth()) {
            Text("Заблокировать консоль")
          }
        }
      }
    }

    item {
      Text("Журнал безопасности audit_log (${auditLogs.size})", style = MaterialTheme.typography.titleMedium)
    }
    items(auditLogs.take(20), key = { it.id }) { log ->
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(10.dp),
      ) {
        Column(modifier = Modifier.padding(10.dp)) {
          Text(
            "${log.actionType} • ${log.actor}",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
          )
          Text(log.details, style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}
