package com.example.clientui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.TgFilterMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ClientTab(val label: String) {
  BROWSER("Браузер"),
  TELEGRAM("Telegram"),
  AUTH("2FA и Доступ"),
  HISTORY("Журнал"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientAppRoot(
  viewModel: ClientViewModel,
  onExitPreview: (() -> Unit)? = null,
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  var selectedTab by remember { mutableIntStateOf(0) }
  val tabs = ClientTab.entries

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isExpanded = maxWidth >= 720.dp

    Scaffold(
      contentWindowInsets = WindowInsets.navigationBars,
      topBar = {
        TopAppBar(
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
          ),
          title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(
                modifier = Modifier
                  .size(10.dp)
                  .clip(CircleShape)
                  .background(
                    if (state.serverOnline) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                  ),
              )
              Spacer(Modifier.width(10.dp))
              Column {
                Text(
                  text = "SMS Browser Client",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                )
                Text(
                  text = "${state.userPhone} → ${state.serverPhone}",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          },
          actions = {
            if (onExitPreview != null) {
              TextButton(
                onClick = onExitPreview,
                modifier = Modifier.testTag("exit_client_preview_button"),
              ) {
                Text("К серверу")
              }
            }
            IconButton(
              onClick = { viewModel.refreshStatus() },
              modifier = Modifier.testTag("client_refresh_status_button"),
            ) {
              Icon(Icons.Default.Refresh, contentDescription = "Обновить статус IPC")
            }
          },
        )
      },
      bottomBar = {
        if (!isExpanded) {
          NavigationBar {
            tabs.forEachIndexed { idx, tab ->
              val selected = selectedTab == idx
              NavigationBarItem(
                selected = selected,
                onClick = { selectedTab = idx },
                modifier = Modifier.testTag("client_nav_${tab.name.lowercase()}"),
                icon = { TabIcon(tab, selected) },
                label = { Text(tab.label, maxLines = 1) },
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        if (isExpanded) {
          NavigationRail(modifier = Modifier.fillMaxHeight()) {
            tabs.forEachIndexed { idx, tab ->
              val selected = selectedTab == idx
              NavigationRailItem(
                selected = selected,
                onClick = { selectedTab = idx },
                modifier = Modifier.testTag("client_rail_${tab.name.lowercase()}"),
                icon = { TabIcon(tab, selected) },
                label = { Text(tab.label) },
              )
            }
          }
        }

        Box(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
          contentAlignment = Alignment.TopCenter,
        ) {
          Column(
            modifier = Modifier
              .fillMaxSize()
              .widthIn(max = 700.dp),
          ) {
            StatusStrip(state.statusMessage, state.serverOnline)
            Spacer(Modifier.height(8.dp))
            when (tabs[selectedTab]) {
              ClientTab.BROWSER -> ClientBrowserTab(state, viewModel)
              ClientTab.TELEGRAM -> ClientTelegramTab(state, viewModel)
              ClientTab.AUTH -> ClientAuthTab(state, viewModel)
              ClientTab.HISTORY -> ClientHistoryTab(state, viewModel)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun TabIcon(tab: ClientTab, selected: Boolean) {
  val icon = when (tab) {
    ClientTab.BROWSER -> if (selected) Icons.Filled.Public else Icons.Outlined.Public
    ClientTab.TELEGRAM -> if (selected) Icons.Filled.Forum else Icons.Outlined.Forum
    ClientTab.AUTH -> if (selected) Icons.Filled.Lock else Icons.Outlined.Lock
    ClientTab.HISTORY -> if (selected) Icons.Filled.History else Icons.Outlined.History
  }
  Icon(icon, contentDescription = tab.label)
}

@Composable
private fun StatusStrip(message: String, online: Boolean) {
  Card(
    colors = CardDefaults.cardColors(
      containerColor = if (online) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
      } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
      },
    ),
    shape = RoundedCornerShape(12.dp),
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = 8.dp),
  ) {
    Text(
      text = message,
      style = MaterialTheme.typography.bodySmall,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientBrowserTab(state: ClientUiState, viewModel: ClientViewModel) {
  val context = LocalContext.current
  val sendSmsPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      viewModel.sendDirectSmsCommand(context, state.customCommand)
    } else {
      viewModel.launchSystemSmsForCommand(context, state.customCommand)
    }
  }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Конструктор SMS-команд", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)

          OutlinedTextField(
            value = state.urlInput,
            onValueChange = viewModel::updateUrlInput,
            label = { Text("URL страницы") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_url_input"),
          )

          OutlinedTextField(
            value = state.customCommand,
            onValueChange = viewModel::updateCustomCommand,
            label = { Text("Итоговая SMS-команда") },
            supportingText = {
              Text(
                "${state.segmentInfo.encoding.name} • ${state.segmentInfo.unitCount} симв. • ${state.segmentInfo.segmentCount} сегм.",
                fontFamily = FontFamily.Monospace,
              )
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_command_input"),
          )

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
              onClick = { viewModel.executeCommandViaIpc(state.customCommand) },
              enabled = !state.isSending,
              modifier = Modifier
                .weight(1f)
                .testTag("client_send_ipc_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Отправить (IPC)")
            }

            OutlinedButton(
              onClick = {
                if (SystemSmsIntentLauncher.hasSendSmsPermission(context)) {
                  viewModel.sendDirectSmsCommand(context, state.customCommand)
                } else {
                  sendSmsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                }
              },
              modifier = Modifier
                .weight(1f)
                .testTag("client_send_sms_intent_button"),
            ) {
              Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("По SMS")
            }
          }

          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("WEB HOME") },
              label = { Text("HOME") },
              leadingIcon = { Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("WEB PREV") },
              label = { Text("PREV") },
              leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("WEB NEXT", appendToReader = true) },
              label = { Text("NEXT (+склейка)") },
              leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("WEB LINKS") },
              label = { Text("LINKS") },
              leadingIcon = { Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("WEB BACK") },
              label = { Text("BACK") },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("WEB REFRESH") },
              label = { Text("REFRESH") },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("SYS STATUS") },
              label = { Text("SYS STATUS") },
            )
          }
        }
      }
    }

    if (state.extractedLinks.isNotEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          shape = RoundedCornerShape(16.dp),
        ) {
          Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Ссылки со страницы", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
              state.extractedLinks.forEach { link ->
                FilterChip(
                  selected = false,
                  onClick = { viewModel.executeCommandViaIpc("WEB LINK ${link.index}") },
                  label = { Text("${link.index}. ${link.label.take(28)}") },
                )
              }
            }
          }
        }
      }
    }

    item {
      Text(
        "Ридер ответов (лента чтения)",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
      )
    }

    if (state.stitchedPages.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Icon(
              Icons.Outlined.Public,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
              "Отправьте команду WEB OPEN <URL> или SYS STATUS, чтобы увидеть склеенную ленту ответа.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    } else {
      items(state.stitchedPages) { chunk ->
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(
            text = chunk,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(14.dp),
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientTelegramTab(state: ClientUiState, viewModel: ClientViewModel) {
  var filterChoice by remember { mutableStateOf("ALL") }

  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Telegram и подписки", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Badge { Text(state.tgAuthState) }
          }
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
              selected = filterChoice == "ALL",
              onClick = {
                filterChoice = "ALL"
                viewModel.executeCommandViaIpc("TG CHATS")
              },
              label = { Text("Все чаты") },
            )
            FilterChip(
              selected = filterChoice == "GROUPS",
              onClick = {
                filterChoice = "GROUPS"
                viewModel.executeCommandViaIpc("TG GROUPS")
              },
              label = { Text("Группы") },
            )
            FilterChip(
              selected = filterChoice == "CHANNELS",
              onClick = {
                filterChoice = "CHANNELS"
                viewModel.executeCommandViaIpc("TG CHANNELS")
              },
              label = { Text("Каналы") },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("TG MORE", appendToReader = true) },
              label = { Text("TG MORE") },
            )
            AssistChip(
              onClick = { viewModel.executeCommandViaIpc("TG SKIP") },
              label = { Text("TG SKIP") },
            )
          }
        }
      }
    }

    if (state.tgChats.isEmpty()) {
      item {
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              "Список чатов пуст или аккаунт Telegram ещё не авторизован.",
              style = MaterialTheme.typography.bodyMedium,
            )
            Button(onClick = { viewModel.loadTelegramChats() }) {
              Text("Загрузить чаты с сервера")
            }
          }
        }
      }
    } else {
      items(state.tgChats, key = { it.chatId }) { chat ->
        val isSub = state.tgSubscriptions.any { it.chatId == chat.chatId && it.isActive }
        Card(
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          shape = RoundedCornerShape(14.dp),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(chat.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
              Text(
                "${chat.type} • ${chat.lastMessagePreview}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            TextButton(onClick = { viewModel.executeCommandViaIpc("TG READ ${chat.chatId}") }) {
              Text("Читать")
            }
            IconButton(
              onClick = {
                val cmd = if (isSub) "TG UNSUB ${chat.chatId}" else "TG SUB ${chat.chatId}"
                viewModel.executeCommandViaIpc(cmd)
              },
            ) {
              Icon(
                imageVector = if (isSub) Icons.Default.NotificationsActive else Icons.Default.NotificationsOff,
                contentDescription = if (isSub) "Отписаться" else "Подписаться",
                tint = if (isSub) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Правила фильтрации и тихие часы", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TgFilterMode.entries.forEach { mode ->
              val label = when (mode) {
                TgFilterMode.ALL -> "Все"
                TgFilterMode.MENTIONS_AND_REPLIES -> "@Упоминания"
                TgFilterMode.KEYWORDS -> "Ключевые слова"
              }
              FilterChip(
                selected = state.tgFilterMode == mode,
                onClick = { viewModel.updateFilterDraft(mode = mode) },
                label = { Text(label) },
              )
            }
          }
          OutlinedTextField(
            value = state.keywordsText,
            onValueChange = { viewModel.updateFilterDraft(keywords = it) },
            label = { Text("Ключевые слова (через запятую)") },
            modifier = Modifier.fillMaxWidth(),
          )
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Тихие часы (${state.quietStartHour}:00 — ${state.quietEndHour}:00)")
            Switch(
              checked = state.quietHoursEnabled,
              onCheckedChange = { viewModel.updateFilterDraft(quietEnabled = it) },
            )
          }
          Button(
            onClick = { viewModel.saveTelegramFilters() },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_save_filters_button"),
          ) {
            Text("Сохранить правила на сервере")
          }
        }
      }
    }
  }
}

@Composable
private fun ClientAuthTab(state: ClientUiState, viewModel: ClientViewModel) {
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Подключение и инвайт-активация", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          OutlinedTextField(
            value = state.userPhone,
            onValueChange = { viewModel.updateConnectionFields(userPhone = it) },
            label = { Text("Ваш номер E.164") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_user_phone_input"),
          )
          OutlinedTextField(
            value = state.serverPhone,
            onValueChange = { viewModel.updateConnectionFields(serverPhone = it) },
            label = { Text("Номер SIM сервера E.164") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_server_phone_input"),
          )
          OutlinedTextField(
            value = state.ipcBaseUrl,
            onValueChange = { viewModel.updateConnectionFields(baseUrl = it) },
            label = { Text("REST/IPC адрес сервера") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_ipc_url_input"),
          )
          OutlinedTextField(
            value = state.ipcToken,
            onValueChange = { viewModel.updateConnectionFields(token = it) },
            label = { Text("IPC Токен") },
            singleLine = true,
            placeholder = { Text("Вставьте токен из настроек сервера") },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_ipc_token_input"),
          )
          Button(
            onClick = {
              viewModel.updateConnectionConfig(
                serverPhone = state.serverPhone,
                userPhone = state.userPhone,
                baseUrl = state.ipcBaseUrl,
                token = state.ipcToken,
              )
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_apply_connection_button"),
          ) {
            Text("Применить параметры подключения")
          }

          HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
              value = state.inviteCodeInput,
              onValueChange = viewModel::updateInviteCode,
              label = { Text("Инвайт-код") },
              modifier = Modifier
                .weight(1f)
                .testTag("client_invite_input"),
            )
            Button(
              onClick = {
                viewModel.executeCommandViaIpc("SYS REG ${state.inviteCodeInput.trim()}")
              },
              modifier = Modifier.testTag("client_activate_invite_button"),
            ) {
              Text("SYS REG")
            }
          }
        }
      }
    }

    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp),
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Безопасная привязка Telegram (2FA через IPC)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
          Text(
            "Коды подтверждения и 2FA пароль передаются только по защищённому каналу REST/IPC и никогда не отправляются через открытые SMS.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text("Текущий статус TDLib: ${state.tgAuthState}", fontWeight = FontWeight.Medium)

          OutlinedTextField(
            value = state.tgPhoneInput,
            onValueChange = { viewModel.updateTgAuthFields(phone = it) },
            label = { Text("Телефон Telegram E.164") },
            modifier = Modifier.fillMaxWidth(),
          )
          Button(
            onClick = { viewModel.startTelegramAuth() },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("client_tg_start_auth_button"),
          ) {
            Text("1. Запросить код Telegram")
          }

          OutlinedTextField(
            value = state.tgCodeInput,
            onValueChange = { viewModel.updateTgAuthFields(code = it) },
            label = { Text("Код подтверждения (оканчивающийся на 2 активирует 2FA)") },
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedButton(
            onClick = { viewModel.submitTelegramCode() },
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text("2. Подтвердить код")
          }

          if (state.tgAuthState == "WAIT_PASSWORD_2FA" || state.tgPasswordInput.isNotEmpty()) {
            OutlinedTextField(
              value = state.tgPasswordInput,
              onValueChange = { viewModel.updateTgAuthFields(password = it) },
              label = { Text("Облачный пароль 2FA") },
              visualTransformation = PasswordVisualTransformation(),
              modifier = Modifier.fillMaxWidth(),
            )
            Button(
              onClick = { viewModel.submitTelegramPassword() },
              modifier = Modifier.fillMaxWidth(),
            ) {
              Text("3. Отправить 2FA пароль")
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ClientHistoryTab(state: ClientUiState, viewModel: ClientViewModel) {
  val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("История SMS-пакетов (${state.messagesHistory.size})", style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = { viewModel.refreshMessages() }) {
          Text("Обновить")
        }
      }
    }
    items(state.messagesHistory, key = { it.id }) { msg ->
      Card(
        colors = CardDefaults.cardColors(
          containerColor = if (msg.direction == "IN") {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
          } else {
            MaterialTheme.colorScheme.surfaceContainerLow
          },
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
              "${msg.direction} • ${msg.status} • ${msg.segmentsCount} сегм.",
              style = MaterialTheme.typography.labelSmall,
              fontFamily = FontFamily.Monospace,
              fontWeight = FontWeight.Bold,
            )
            Text(
              fmt.format(Date(msg.timestamp)),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(msg.body, style = MaterialTheme.typography.bodySmall)
        }
      }
    }
  }
}
