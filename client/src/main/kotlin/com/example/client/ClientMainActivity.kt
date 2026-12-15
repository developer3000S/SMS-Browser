package com.example.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.clientui.ClientAppRoot
import com.example.clientui.ClientViewModel

private val ClientDarkScheme = darkColorScheme(
  primary = Color(0xFF10B981),
  onPrimary = Color(0xFF04261B),
  primaryContainer = Color(0xFF064E3B),
  secondary = Color(0xFF38BDF8),
  background = Color(0xFF0B1324),
  surface = Color(0xFF0F192D),
  surfaceContainerLow = Color(0xFF132038),
  surfaceContainer = Color(0xFF182844),
  surfaceContainerHigh = Color(0xFF1E3254),
)

class ClientMainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      MaterialTheme(colorScheme = ClientDarkScheme) {
        val vm: ClientViewModel = viewModel(
          factory = ClientViewModel.Factory(context = applicationContext, ipcToken = ""),
        )
        ClientAppRoot(viewModel = vm)
      }
    }
  }
}
