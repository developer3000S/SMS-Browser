package com.example

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.clientui.ClientGatewayTransport
import com.example.clientui.ClientPreferencesRepository
import com.example.clientui.ClientViewModel
import com.example.core.security.KeystoreCryptoManager
import com.example.core.settings.DataStoreSettingsRepository
import com.example.domain.model.IpcCommandRequest
import com.example.domain.model.IpcCommandResponse
import com.example.domain.model.IpcMessageDto
import com.example.domain.model.IpcServerStatusResponse
import com.example.domain.model.IpcTgAuthCodeRequest
import com.example.domain.model.IpcTgAuthPasswordRequest
import com.example.domain.model.IpcTgAuthStartRequest
import com.example.domain.model.IpcTgAuthStatusResponse
import com.example.domain.model.IpcTgChatsResponse
import com.example.domain.model.IpcTgFilterUpdateRequest
import com.example.domain.model.TgFilterMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ClientSettingsPersistenceRobolectricTest {

  private class FakeClientTransport : ClientGatewayTransport {
    override suspend fun getServerStatus(baseUrl: String, token: String) = Result.success(
      IpcServerStatusResponse(
        running = true,
        online = true,
        serverPhone = "+79000000001",
        activeUsers = 1,
        activeTgSessions = 0,
        pendingQueue = 0,
      ),
    )

    override suspend fun sendCommand(baseUrl: String, token: String, request: IpcCommandRequest) =
      Result.failure<IpcCommandResponse>(UnsupportedOperationException())

    override suspend fun fetchMessages(baseUrl: String, token: String, userPhone: String) =
      Result.success(emptyList<IpcMessageDto>())

    override suspend fun startTelegramAuth(baseUrl: String, token: String, req: IpcTgAuthStartRequest) =
      Result.failure<IpcTgAuthStatusResponse>(UnsupportedOperationException())

    override suspend fun submitTelegramCode(baseUrl: String, token: String, req: IpcTgAuthCodeRequest) =
      Result.failure<IpcTgAuthStatusResponse>(UnsupportedOperationException())

    override suspend fun submitTelegramPassword(baseUrl: String, token: String, req: IpcTgAuthPasswordRequest) =
      Result.failure<IpcTgAuthStatusResponse>(UnsupportedOperationException())

    override suspend fun getTelegramChats(baseUrl: String, token: String, userPhone: String) =
      Result.failure<IpcTgChatsResponse>(UnsupportedOperationException())

    override suspend fun updateTelegramFilters(baseUrl: String, token: String, req: IpcTgFilterUpdateRequest) =
      Result.success(Unit)
  }

  @Test
  fun `ClientViewModel persists connection, IPC token, URL, and Telegram filters across restart`() = runBlocking {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val repo1 = ClientPreferencesRepository(app)
    val vm1 = ClientViewModel(
      transport = FakeClientTransport(),
      preferencesRepository = repo1,
    )
    delay(150L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()

    vm1.updateConnectionConfig(
      serverPhone = "+79165554433",
      userPhone = "+79161112233",
      baseUrl = "http://127.0.0.1:9988",
      token = "custom-ipc-token-99",
    )
    vm1.updateUrlInput("https://news.ycombinator.com")
    vm1.updateTgAuthFields(phone = "+79169998877")
    vm1.updateFilterDraft(
      mode = TgFilterMode.KEYWORDS,
      keywords = "срочно, релиз",
      quietEnabled = true,
      quietStart = 22,
      quietEnd = 8,
    )
    delay(450L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()

    // Verify persisted state on disk
    val persisted = ClientPreferencesRepository(app).load()
    assertEquals("custom-ipc-token-99", persisted.ipcToken)
    assertEquals("+79165554433", persisted.serverPhone)

    // Simulate full app restart with a fresh Repository + ViewModel instance
    val repo2 = ClientPreferencesRepository(app)
    val vm2 = ClientViewModel(
      transport = FakeClientTransport(),
      preferencesRepository = repo2,
    )
    delay(250L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    delay(50L)
    Shadows.shadowOf(Looper.getMainLooper()).idle()

    val restored = vm2.uiState.value
    assertEquals("+79165554433", restored.serverPhone)
    assertEquals("+79161112233", restored.userPhone)
    assertEquals("http://127.0.0.1:9988", restored.ipcBaseUrl)
    assertEquals("custom-ipc-token-99", restored.ipcToken)
    assertEquals("https://news.ycombinator.com", restored.urlInput)
    assertEquals("+79169998877", restored.tgPhoneInput)
    assertEquals(TgFilterMode.KEYWORDS, restored.tgFilterMode)
    assertEquals("срочно, релиз", restored.keywordsText)
    assertTrue(restored.quietHoursEnabled)
    assertEquals(22, restored.quietStartHour)
    assertEquals(8, restored.quietEndHour)
  }

  @Test
  fun `DataStoreSettingsRepository generates and updates persistent server IPC token`() = runBlocking {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val settingsRepo = DataStoreSettingsRepository(app, KeystoreCryptoManager())

    val initial = settingsRepo.getOrCreateIpcToken()
    assertTrue(initial.isNotBlank())

    val updated = settingsRepo.setIpcToken("server-token-2026")
    assertEquals("server-token-2026", updated)
    assertEquals("server-token-2026", settingsRepo.ipcTokenFlow.first())
    assertEquals("server-token-2026", settingsRepo.getOrCreateIpcToken())
  }
}
