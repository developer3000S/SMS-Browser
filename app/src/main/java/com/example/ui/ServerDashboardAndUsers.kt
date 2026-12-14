package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.InviteCode
import com.example.domain.model.ServerConfig
import com.example.domain.model.ServerHealthSnapshot
import com.example.domain.model.UserStatus
import com.example.domain.model.UserWithPermissions

@Composable
fun ServerDashboardScreen(
  health: ServerHealthSnapshot,
  config: ServerConfig,
  nowMs: Long,
  smsPermissionsGranted: Boolean,
  hardwareSmsEnabled: Boolean,
  onToggleService: (Boolean) -> Unit,
  onRequestSmsPermissions: () -> Unit,
  onToggleHardwareSms: (Boolean) -> Unit,
  onOpenClientPreview: () -> Unit,
  onDispatchQueueNow: () -> Unit,
) {
  val uptimeSec = if (health.isRunning && health.startedAt > 0L) {
    ((nowMs - health.startedAt).coerceAtLeast(0L) / 1000L)
  } else {
    0L
  }
  val uptimeFormatted = String.format("%02d:%02d:%02d", uptimeSec / 3600, (uptimeSec % 3600) / 60, uptimeSec % 60)

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(20.dp),
      ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column {
              Text(
                text = if (health.isRunning) "Шлюз активен (24/7)" else "Шлюз остановлен",
                style = MaterialTheme.typography.titleLarge,
                color = if (health.isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
              )
              Text(
                text = "Uptime: $uptimeFormatted • SIM: ${config.serverPhoneNumber}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            FilledTonalButton(
              onClick = { onToggleService(!health.isRunning) },
              modifier = Modifier.testTag("dashboard_toggle_service_button"),
            ) {
              Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text(if (health.isRunning) "Стоп" else "Старт")
            }
          }

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
              onClick = onOpenClientPreview,
              modifier = Modifier
                .weight(1f)
                .testTag("dashboard_open_client_preview_button"),
            ) {
              Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Открыть Client App")
            }
            OutlinedButton(
              onClick = onDispatchQueueNow,
              modifier = Modifier.testTag("dashboard_dispatch_queue_button"),
            ) {
              Text("Очередь (${health.pendingQueueCount})")
            }
          }
        }
      }
    }

    item {
      Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        MetricCard(
          title = "Принято SMS",
          value = health.inboundToday.toString(),
          subtitle = "сегм. за сутки",
          modifier = Modifier.weight(1f),
        )
        MetricCard(
          title = "Отправлено SMS",
          value = health.outboundToday.toString(),
          subtitle = "ожидает: ${health.pendingQueueCount}",
          modifier = Modifier.weight(1f),
        )
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Состояние подсистем", style = MaterialTheme.typography.titleMedium)
          StatusRow(
            icon = Icons.Default.SignalCellularAlt,
            label = "Сотовая сеть / SIM",
            value = health.simStateLabel,
            ok = true,
          )
          StatusRow(
            icon = Icons.Default.Wifi,
            label = "Интернет-канал",
            value = if (health.isOnline) "Подключен" else "Нет сети",
            ok = health.isOnline,
          )
          StatusRow(
            icon = Icons.Default.Public,
            label = "Internet Engine (OkHttp + Jsoup + SSRF)",
            value = if (health.webEngineReady) "Готов" else "Офлайн",
            ok = health.webEngineReady,
          )
          StatusRow(
            icon = Icons.Default.Forum,
            label = "Telegram Engine (TDLib Pool)",
            value = "${health.activeTdLibSessions} активн. сессий",
            ok = true,
          )
          StatusRow(
            icon = Icons.Default.Warning,
            label = "Circuit Breaker",
            value = if (health.circuitBreakerTripped) "СРАБОТАЛ" else "Норма (лимит ${config.circuitBreakerMaxSmsPerMinute}/мин)",
            ok = !health.circuitBreakerTripped,
          )
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Прямой SMS-шлюз (SmsManager + SMS_RECEIVED)", style = MaterialTheme.typography.titleMedium)
          Text(
            text = if (smsPermissionsGranted) {
              "Разрешения RECEIVE_SMS / SEND_SMS / READ_SMS активны. Сервер принимает и отправляет реальные SMS в фоне."
            } else {
              "Требуются системные разрешения RECEIVE_SMS, SEND_SMS и READ_SMS для фоновой работы сотовой связи."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (smsPermissionsGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text("Отправка через SmsManager", style = MaterialTheme.typography.bodyMedium)
            Switch(
              checked = hardwareSmsEnabled,
              onCheckedChange = onToggleHardwareSms,
              modifier = Modifier.testTag("dashboard_hardware_sms_switch"),
            )
          }
          if (!smsPermissionsGranted) {
            Button(
              onClick = onRequestSmsPermissions,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("dashboard_grant_sms_permissions_button"),
            ) {
              Text("Выдать разрешения SMS")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun MetricCard(
  title: String,
  value: String,
  subtitle: String,
  modifier: Modifier = Modifier,
) {
  Card(
    modifier = modifier,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    shape = RoundedCornerShape(16.dp),
  ) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
      Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
  }
}

@Composable
private fun StatusRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  value: String,
  ok: Boolean,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
      Icon(
        icon,
        contentDescription = null,
        tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        modifier = Modifier.size(18.dp),
      )
      Spacer(Modifier.width(10.dp))
      Text(label, style = MaterialTheme.typography.bodyMedium)
    }
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerUsersScreen(
  users: List<UserWithPermissions>,
  invites: List<InviteCode>,
  onCreateInvite: (String) -> Unit,
  onToggleBlock: (Long, UserStatus) -> Unit,
  onUpdatePermissions: (com.example.domain.model.UserServicePermissions, Int) -> Unit,
) {
  var targetPhoneDraft by remember { mutableStateOf("") }
  val clipboard = LocalClipboardManager.current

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
          Text("Генерация инвайт-кода (Invite-only)", style = MaterialTheme.typography.titleMedium)
          OutlinedTextField(
            value = targetPhoneDraft,
            onValueChange = { targetPhoneDraft = it },
            label = { Text("Привязка к номеру E.164 (опционально)") },
            placeholder = { Text("+79991234567") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("users_invite_phone_input"),
          )
          Button(
            onClick = {
              onCreateInvite(targetPhoneDraft)
              targetPhoneDraft = ""
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("users_generate_invite_button"),
          ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Создать одноразовый инвайт (24ч)")
          }

          if (invites.isNotEmpty()) {
            Text("Последние инвайты", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              invites.take(6).forEach { inv ->
                val used = inv.usedByUserId != null
                AssistChip(
                  onClick = { clipboard.setText(AnnotatedString(inv.code)) },
                  label = {
                    Text(
                      if (used) "${inv.code} (исп.)" else inv.code,
                      fontFamily = FontFamily.Monospace,
                    )
                  },
                  trailingIcon = {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Копировать код", modifier = Modifier.size(14.dp))
                  },
                )
              }
            }
          }
        }
      }
    }

    item {
      Text("Абоненты (${users.size})", style = MaterialTheme.typography.titleMedium)
    }

    if (users.isEmpty()) {
      item {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
          Text(
            text = "Пока нет активированных абонентов. Создайте инвайт-код выше и активируйте его командой SYS REG <КОД>.",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
          )
        }
      }
    } else {
      items(users, key = { it.user.id }) { item ->
        val u = item.user
        val p = item.permissions
        var smsLimitDraft by remember(u.id, u.dailySmsLimit) { mutableStateOf(u.dailySmsLimit.toString()) }

        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          shape = RoundedCornerShape(16.dp),
        ) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column {
                Text(u.phoneE164, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                Text(
                  "ID ${u.id} • ${u.status.name} • Расход сегодня: ${item.outboundToday}/${u.dailySmsLimit}",
                  style = MaterialTheme.typography.bodySmall,
                  color = if (u.status == UserStatus.ACTIVE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
              }
              IconButton(
                onClick = { onToggleBlock(u.id, u.status) },
                modifier = Modifier.testTag("user_block_toggle_${u.id}"),
              ) {
                Icon(
                  imageVector = if (u.status == UserStatus.ACTIVE) Icons.Default.CheckCircle else Icons.Default.Block,
                  contentDescription = "Блокировка доступа",
                  tint = if (u.status == UserStatus.ACTIVE) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
              }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text("WEB", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(6.dp))
                Switch(
                  checked = p.webEnabled,
                  onCheckedChange = { onUpdatePermissions(p.copy(webEnabled = it), u.dailySmsLimit) },
                )
              }
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text("TG", style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(6.dp))
                Switch(
                  checked = p.tgEnabled,
                  onCheckedChange = { onUpdatePermissions(p.copy(tgEnabled = it), u.dailySmsLimit) },
                )
              }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              OutlinedTextField(
                value = smsLimitDraft,
                onValueChange = { smsLimitDraft = it.filter { ch -> ch.isDigit() } },
                label = { Text("Лимит SMS/сут") },
                singleLine = true,
                modifier = Modifier.weight(1f),
              )
              TextButton(
                onClick = {
                  val parsed = smsLimitDraft.toIntOrNull() ?: u.dailySmsLimit
                  onUpdatePermissions(p, parsed)
                },
              ) {
                Text("Сохранить")
              }
            }
          }
        }
      }
    }
  }
}
