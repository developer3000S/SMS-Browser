package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.clientui.ClientAppRoot
import com.example.clientui.ClientViewModel
import com.example.service.ServerForegroundService
import com.example.service.ServerRuntimeBridge
import com.example.ui.PinLockScreen
import com.example.ui.ServerDashboardScreen
import com.example.ui.ServerMonitorScreen
import com.example.ui.ServerSettingsScreen
import com.example.ui.ServerTelegramManagerScreen
import com.example.ui.ServerUsersScreen
import com.example.ui.theme.SmsBrowserTheme
import kotlinx.serialization.Serializable

sealed interface AdminRoute {
  @Serializable data object Dashboard : AdminRoute
  @Serializable data object Users : AdminRoute
  @Serializable data object Monitor : AdminRoute
  @Serializable data object Telegram : AdminRoute
  @Serializable data object Settings : AdminRoute
  @Serializable data object ClientPreview : AdminRoute
}

class MainActivity : FragmentActivity() {

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    // FLAG_SECURE protects sensitive PIN, 2FA codes, and subscriber logs on physical devices,
    // while avoiding black-screen capture masking in the Android Streaming Emulator Preview.
    if (!isRunningOnEmulator()) {
      window.setFlags(
        WindowManager.LayoutParams.FLAG_SECURE,
        WindowManager.LayoutParams.FLAG_SECURE,
      )
    }

    val app = application as SmsBrowserApplication
    val canBiometric = BiometricManager.from(this).canAuthenticate(
      BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
    ) == BiometricManager.BIOMETRIC_SUCCESS

    setContent {
      SmsBrowserTheme {
        val adminVm: ServerAdminViewModel = viewModel(
          factory = ServerAdminViewModel.Factory(this, app.container),
        )
        val lockState by adminVm.lockState.collectAsStateWithLifecycle()

        if (!lockState.isUnlocked) {
          PinLockScreen(
            pinError = lockState.pinError,
            canUseBiometric = canBiometric,
            onSubmitPin = adminVm::unlockWithPin,
            onBiometricClick = {
              launchBiometricPrompt(
                onSuccess = adminVm::unlockWithBiometric,
              )
            },
          )
        } else {
          ServerAdminHost(adminVm)
        }
      }
    }
  }

  private fun launchBiometricPrompt(onSuccess: () -> Unit) {
    val executor = ContextCompat.getMainExecutor(this)
    val prompt = BiometricPrompt(
      this,
      executor,
      object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
          onSuccess()
        }
      },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
      .setTitle("Разблокировка SMS Browser Server")
      .setSubtitle("Подтвердите личность администратора")
      .setAllowedAuthenticators(
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL,
      )
      .build()
    prompt.authenticate(info)
  }

  override fun onStart() {
    super.onStart()
    if (!ServerRuntimeBridge.isServiceRunning.value) {
      runCatching { ServerForegroundService.start(this) }
    }
  }

  private fun isRunningOnEmulator(): Boolean {
    val fingerprint = Build.FINGERPRINT.lowercase()
    val model = Build.MODEL.lowercase()
    val manufacturer = Build.MANUFACTURER.lowercase()
    val brand = Build.BRAND.lowercase()
    val device = Build.DEVICE.lowercase()
    val product = Build.PRODUCT.lowercase()
    val hardware = Build.HARDWARE.lowercase()
    return fingerprint.startsWith("generic") ||
      fingerprint.startsWith("unknown") ||
      fingerprint.contains("emulator") ||
      fingerprint.contains("test-keys") ||
      model.contains("google_sdk") ||
      model.contains("emulator") ||
      model.contains("android sdk built for") ||
      manufacturer.contains("genymotion") ||
      (brand.startsWith("generic") && device.startsWith("generic")) ||
      product.contains("sdk_gphone") ||
      product.contains("emulator") ||
      product.contains("cuttlefish") ||
      hardware.contains("goldfish") ||
      hardware.contains("ranchu") ||
      hardware.contains("vsoc")
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServerAdminHost(adminVm: ServerAdminViewModel) {
  val navController = rememberNavController()
  val backStackEntry by navController.currentBackStackEntryAsState()
  val destination = backStackEntry?.destination
  val lockState by adminVm.lockState.collectAsStateWithLifecycle()
  val health by adminVm.health.collectAsStateWithLifecycle()
  val users by adminVm.users.collectAsStateWithLifecycle()
  val invites by adminVm.invites.collectAsStateWithLifecycle()
  val messages by adminVm.messages.collectAsStateWithLifecycle()
  val queue by adminVm.queue.collectAsStateWithLifecycle()
  val tgAccounts by adminVm.tgAccounts.collectAsStateWithLifecycle()
  val auditLogs by adminVm.auditLogs.collectAsStateWithLifecycle()
  val config by adminVm.config.collectAsStateWithLifecycle()
  val liveIpcToken by adminVm.ipcToken.collectAsStateWithLifecycle()
  val nowMs by adminVm.currentTimeMs.collectAsStateWithLifecycle()
  val smsPermissionsGranted by adminVm.smsPermissionsGranted.collectAsStateWithLifecycle()
  val hardwareSmsEnabled by adminVm.hardwareSmsEnabled.collectAsStateWithLifecycle()

  val smsPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestMultiplePermissions(),
  ) {
    adminVm.refreshSmsPermissions()
  }

  val requestAllGatewayPermissions: () -> Unit = {
    val perms = buildList {
      add(Manifest.permission.RECEIVE_SMS)
      add(Manifest.permission.SEND_SMS)
      add(Manifest.permission.READ_SMS)
      add(Manifest.permission.READ_PHONE_STATE)
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        add(Manifest.permission.POST_NOTIFICATIONS)
      }
    }.toTypedArray()
    smsPermissionLauncher.launch(perms)
  }

  LaunchedEffect(Unit) {
    if (!smsPermissionsGranted) {
      requestAllGatewayPermissions()
    }
  }

  val snackbarHostState = remember { SnackbarHostState() }
  LaunchedEffect(lockState.statusBanner) {
    val msg = lockState.statusBanner
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      adminVm.clearBanner()
    }
  }

  val exportLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
  ) { uri ->
    if (uri != null) adminVm.exportBackup(uri)
  }

  val importLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) adminVm.importBackup(uri)
  }

  val isClientPreview = destination?.hasRoute<AdminRoute.ClientPreview>() == true

  if (isClientPreview) {
    BackHandler { navController.popBackStack() }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val resolvedToken = liveIpcToken.ifBlank { adminVm.getIpcToken() }
    val clientVm: ClientViewModel = viewModel(
      key = "embedded_client_$resolvedToken",
      factory = ClientViewModel.Factory(
        context = appContext,
        ipcToken = resolvedToken,
        serverPhone = config.serverPhoneNumber,
      ),
    )
    ClientAppRoot(
      viewModel = clientVm,
      onExitPreview = { navController.popBackStack() },
    )
    return
  }

  val navItems = listOf(
    Triple(AdminRoute.Dashboard, stringResource(R.string.nav_dashboard), Icons.Filled.Dashboard to Icons.Outlined.Dashboard),
    Triple(AdminRoute.Users, stringResource(R.string.nav_users), Icons.Filled.Group to Icons.Outlined.Group),
    Triple(AdminRoute.Monitor, stringResource(R.string.nav_monitor), Icons.Filled.MonitorHeart to Icons.Outlined.MonitorHeart),
    Triple(AdminRoute.Telegram, stringResource(R.string.nav_telegram), Icons.Filled.Forum to Icons.Outlined.Forum),
    Triple(AdminRoute.Settings, stringResource(R.string.nav_settings), Icons.Filled.Settings to Icons.Outlined.Settings),
  )

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val isExpanded = maxWidth >= 720.dp

    Scaffold(
      contentWindowInsets = WindowInsets.navigationBars,
      snackbarHost = { SnackbarHost(snackbarHostState) },
      topBar = {
        TopAppBar(
          title = {
            Text(
              text = stringResource(R.string.app_name),
              style = MaterialTheme.typography.titleLarge,
            )
          },
        )
      },
      bottomBar = {
        if (!isExpanded) {
          NavigationBar {
            navItems.forEach { (route, label, icons) ->
              val selected = destination?.hasRoute(route::class) == true
              NavigationBarItem(
                selected = selected,
                onClick = {
                  navController.navigate(route) {
                    popUpTo(AdminRoute.Dashboard) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                  }
                },
                modifier = Modifier.testTag("admin_nav_${route::class.simpleName?.lowercase()}"),
                icon = { Icon(if (selected) icons.first else icons.second, contentDescription = label) },
                label = { Text(label, maxLines = 1) },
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
            navItems.forEach { (route, label, icons) ->
              val selected = destination?.hasRoute(route::class) == true
              NavigationRailItem(
                selected = selected,
                onClick = {
                  navController.navigate(route) {
                    popUpTo(AdminRoute.Dashboard) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                  }
                },
                icon = { Icon(if (selected) icons.first else icons.second, contentDescription = label) },
                label = { Text(label) },
              )
            }
          }
        }

        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.TopCenter,
        ) {
          NavHost(
            navController = navController,
            startDestination = AdminRoute.Dashboard,
            modifier = Modifier
              .fillMaxSize()
              .widthIn(max = 760.dp),
          ) {
            composable<AdminRoute.Dashboard> {
              ServerDashboardScreen(
                health = health,
                config = config,
                nowMs = nowMs,
                smsPermissionsGranted = smsPermissionsGranted,
                hardwareSmsEnabled = hardwareSmsEnabled,
                onToggleService = adminVm::toggleForegroundService,
                onRequestSmsPermissions = requestAllGatewayPermissions,
                onToggleHardwareSms = adminVm::toggleHardwareSmsMode,
                onOpenClientPreview = { navController.navigate(AdminRoute.ClientPreview) },
                onDispatchQueueNow = adminVm::dispatchQueueNow,
              )
            }
            composable<AdminRoute.Users> {
              ServerUsersScreen(
                users = users,
                invites = invites,
                onCreateInvite = adminVm::generateInvite,
                onToggleBlock = adminVm::toggleUserBlock,
                onUpdatePermissions = adminVm::updateUserPermissions,
              )
            }
            composable<AdminRoute.Monitor> {
              ServerMonitorScreen(
                messages = messages,
                queue = queue,
                onSimulateInbound = adminVm::simulateInboundSms,
                onDispatchQueueNow = adminVm::dispatchQueueNow,
              )
            }
            composable<AdminRoute.Telegram> {
              ServerTelegramManagerScreen(
                users = users,
                accounts = tgAccounts,
                onStartAuth = adminVm::startTelegramAuth,
                onSubmitCode = adminVm::submitTelegramCode,
                onSubmitPassword = adminVm::submitTelegramPassword,
                onReconnect = adminVm::reconnectTelegram,
                onReset = adminVm::resetTelegram,
                onInjectTestMessage = adminVm::injectTestTelegramMessage,
              )
            }
            composable<AdminRoute.Settings> {
              ServerSettingsScreen(
                config = config,
                auditLogs = auditLogs,
                ipcToken = liveIpcToken.ifBlank { adminVm.getIpcToken() },
                onSaveConfig = adminVm::saveConfig,
                onSaveIpcToken = adminVm::updateIpcToken,
                onRegenerateIpcToken = adminVm::regenerateIpcToken,
                onChangePin = adminVm::changeAdminPin,
                onExportBackupClick = { exportLauncher.launch("sms_browser_backup.enc") },
                onImportBackupClick = { importLauncher.launch(arrayOf("*/*")) },
                onLockNow = adminVm::lockConsole,
              )
            }
            composable<AdminRoute.ClientPreview> {
              // Handled above via early return with BackHandler
            }
          }
        }
      }
    }
  }
}
