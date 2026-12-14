package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R

@Composable
fun PinLockScreen(
  pinError: String?,
  canUseBiometric: Boolean,
  onSubmitPin: (String) -> Unit,
  onBiometricClick: () -> Unit,
) {
  var pin by remember { mutableStateOf("") }

  Scaffold { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            listOf(
              MaterialTheme.colorScheme.background,
              MaterialTheme.colorScheme.surfaceContainerLow,
            ),
          ),
        )
        .padding(innerPadding)
        .padding(24.dp),
      contentAlignment = Alignment.Center,
    ) {
      Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.widthIn(max = 420.dp),
      ) {
        Column(
          modifier = Modifier.padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
          Box(
            modifier = Modifier
              .size(56.dp)
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              Icons.Default.Lock,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.size(28.dp),
            )
          }

          Text(
            text = stringResource(R.string.pin_lock_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
          )
          Text(
            text = stringResource(R.string.pin_lock_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )

          Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(4) { idx ->
              val filled = idx < pin.length
              Box(
                modifier = Modifier
                  .size(16.dp)
                  .clip(CircleShape)
                  .background(
                    if (filled) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                  ),
              )
            }
          }

          if (pinError != null) {
            Text(
              text = pinError,
              color = MaterialTheme.colorScheme.error,
              style = MaterialTheme.typography.bodySmall,
            )
          }

          val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
          )
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEach { row ->
              Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { digit ->
                  FilledTonalButton(
                    onClick = {
                      if (pin.length < 6) {
                        val next = pin + digit
                        pin = next
                        if (next.length == 4) {
                          onSubmitPin(next)
                        }
                      }
                    },
                    modifier = Modifier
                      .size(72.dp, 56.dp)
                      .testTag("pin_key_$digit"),
                  ) {
                    Text(digit, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                  }
                }
              }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              OutlinedButton(
                onClick = { if (pin.isNotEmpty()) pin = pin.dropLast(1) },
                modifier = Modifier
                  .size(72.dp, 56.dp)
                  .testTag("pin_key_backspace"),
              ) {
                Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Стереть")
              }
              FilledTonalButton(
                onClick = {
                  if (pin.length < 6) {
                    val next = pin + "0"
                    pin = next
                    if (next.length == 4) onSubmitPin(next)
                  }
                },
                modifier = Modifier
                  .size(72.dp, 56.dp)
                  .testTag("pin_key_0"),
              ) {
                Text("0", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
              }
              Button(
                onClick = { onSubmitPin(pin) },
                enabled = pin.length >= 4,
                modifier = Modifier
                  .size(72.dp, 56.dp)
                  .testTag("pin_submit_button"),
              ) {
                Text("OK")
              }
            }
          }

          if (canUseBiometric) {
            Spacer(Modifier.height(4.dp))
            OutlinedButton(
              onClick = onBiometricClick,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("pin_biometric_button"),
            ) {
              Icon(Icons.Default.Fingerprint, contentDescription = null)
              Text("  Войти по биометрии")
            }
          }
        }
      }
    }
  }
}
