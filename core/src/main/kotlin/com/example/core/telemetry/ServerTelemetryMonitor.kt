package com.example.core.telemetry

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DeviceRadioStatus(
  val isInternetConnected: Boolean = true,
  val transportLabel: String = "Wi-Fi / Cellular",
  val simStateLabel: String = "SIM Ready",
  val signalBars: Int = 4,
)

class ServerTelemetryMonitor(context: Context) {
  private val connectivityManager =
    context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
  private val telephonyManager =
    context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

  private val _status = MutableStateFlow(readCurrentStatus())
  val status: StateFlow<DeviceRadioStatus> = _status.asStateFlow()

  private val networkCallback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) = refresh()
    override fun onLost(network: Network) = refresh()
    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = refresh()
  }

  init {
    runCatching {
      connectivityManager?.registerDefaultNetworkCallback(networkCallback)
    }
  }

  fun refresh() {
    _status.value = readCurrentStatus()
  }

  private fun readCurrentStatus(): DeviceRadioStatus {
    val cm = connectivityManager
    val active = cm?.activeNetwork
    val caps = if (cm != null && active != null) cm.getNetworkCapabilities(active) else null
    val online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    val transport = when {
      caps == null -> "Offline"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "LTE / 5G"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
      else -> "Network Active"
    }

    val simLabel = when (telephonyManager?.simState) {
      TelephonyManager.SIM_STATE_READY -> {
        val op = telephonyManager.networkOperatorName?.takeIf { it.isNotBlank() } ?: "Carrier"
        "SIM Ready ($op)"
      }
      TelephonyManager.SIM_STATE_ABSENT -> "No SIM (Gateway IPC Mode)"
      else -> "SIM Standby (Gateway IPC)"
    }

    return DeviceRadioStatus(
      isInternetConnected = online,
      transportLabel = transport,
      simStateLabel = simLabel,
      signalBars = if (telephonyManager?.simState == TelephonyManager.SIM_STATE_READY) 4 else 3,
    )
  }
}
