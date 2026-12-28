package com.bitcoinai.analyst.ui.alerts

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.bitcoinai.analyst.alerts.AlertSetting
import com.bitcoinai.analyst.alerts.AlertType
import com.bitcoinai.analyst.data.local.AlertEventEntity
import com.bitcoinai.analyst.ui.Fmt
import com.bitcoinai.analyst.ui.components.NoticeBanner
import com.bitcoinai.analyst.ui.components.Pill
import com.bitcoinai.analyst.ui.components.SectionCard
import com.bitcoinai.analyst.ui.theme.AppColors
import kotlin.math.roundToInt

private fun sliderStep(type: AlertType): Double = when (type) {
    AlertType.PRICE_CHANGE -> 0.5
    AlertType.RSI -> 1.0
    AlertType.VOLUME_SPIKE -> 0.2
    AlertType.VOLATILITY_SPIKE -> 0.5
    else -> 0.0
}

@Composable
fun AlertsScreen(viewModel: AlertsViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var notificationsAllowed by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("Alerts", style = MaterialTheme.typography.headlineMedium, color = AppColors.TextPrimary)
            Text(
                "Optional notifications for BTC/USDT conditions. Background checks run about every 15 minutes when the network is available.",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }

        item {
            SectionCard(title = "Notifications", subtitle = "System permission and background checks") {
                if (notificationsAllowed) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("ALLOWED", AppColors.Bullish)
                        Text("Alert notifications can be shown on this device.", style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
                    }
                } else {
                    NoticeBanner("Notifications are blocked, so alerts cannot be delivered. Enable them in system settings.", AppColors.Warning)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                            Text("Allow notifications")
                        }
                    } else {
                        OutlinedButton(onClick = {
                            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            context.startActivity(intent)
                        }) { Text("Open notification settings") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { viewModel.runCheckNow() }, enabled = !state.checking) {
                        Text("Run check now")
                    }
                    if (state.checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = AppColors.Primary)
                }
                state.message?.let { NoticeBanner(it, if (state.messageIsError) AppColors.Bearish else AppColors.Bullish) }
                Text(
                    "Android may delay background checks to save battery. Alerts use crossing logic and a per-type cooldown to avoid repeated notifications.",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
                )
            }
        }

        item {
            SectionCard(title = "Alert rules", subtitle = "Enable only what you need. Changes are saved locally on this device.") {
                state.settings.forEachIndexed { index, setting ->
                    AlertRuleRow(
                        setting = setting,
                        onEnabledChange = { viewModel.setEnabled(setting.type, it) },
                        onThresholdChange = { viewModel.setThreshold(setting.type, it) },
                    )
                    if (index != state.settings.lastIndex) {
                        androidx.compose.material3.HorizontalDivider(color = AppColors.Outline)
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Alert history",
                subtitle = "Alerts triggered on this device (latest 30)",
                trailing = {
                    if (state.events.isNotEmpty()) {
                        TextButton(onClick = { viewModel.clearEvents() }) { Text("Clear") }
                    }
                },
            ) {
                if (state.events.isEmpty()) {
                    Text("No alerts have been triggered yet.", style = MaterialTheme.typography.bodyMedium, color = AppColors.TextSecondary)
                } else {
                    state.events.forEach { AlertEventItem(it) }
                }
            }
        }

        item {
            Text(
                "Alerts are informational notifications about market data. They are not trading instructions, and this app never places orders.",
                style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun AlertRuleRow(
    setting: AlertSetting,
    onEnabledChange: (Boolean) -> Unit,
    onThresholdChange: (Double) -> Unit,
) {
    val type = setting.type
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(type.title, style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary)
                Text(type.description, style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
            }
            Switch(checked = setting.enabled, onCheckedChange = onEnabledChange)
        }
        if (type.hasThreshold) {
            val step = sliderStep(type)
            var sliderValue by remember(type, setting.threshold) { mutableFloatStateOf(setting.threshold.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    onValueChangeFinished = {
                        val rounded = if (step > 0) (sliderValue / step).roundToInt() * step else sliderValue.toDouble()
                        val clamped = rounded.coerceIn(type.minThreshold, type.maxThreshold)
                        onThresholdChange(clamped)
                    },
                    valueRange = type.minThreshold.toFloat()..type.maxThreshold.toFloat(),
                    enabled = setting.enabled,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    thresholdLabel(type, setting.threshold),
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.TextPrimary,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(type.thresholdLabel ?: "", style = MaterialTheme.typography.labelSmall, color = AppColors.TextSecondary)
        }
        if (setting.lastTriggeredAt > 0L) {
            Text(
                "Last triggered ${Fmt.dateTime(setting.lastTriggeredAt)}",
                style = MaterialTheme.typography.labelSmall, color = AppColors.TextSecondary,
            )
        }
    }
}

private fun thresholdLabel(type: AlertType, value: Double): String = when (type) {
    AlertType.PRICE_CHANGE -> String.format(java.util.Locale.US, "%.1f%%", value)
    AlertType.RSI -> String.format(java.util.Locale.US, "%.0f / %.0f", value, 100.0 - value)
    AlertType.VOLUME_SPIKE -> String.format(java.util.Locale.US, "%.1fx", value)
    AlertType.VOLATILITY_SPIKE -> String.format(java.util.Locale.US, "%.1f%%", value)
    else -> ""
}

@Composable
private fun AlertEventItem(event: AlertEventEntity) {
    val type = AlertType.fromKey(event.type)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(event.title, style = MaterialTheme.typography.titleSmall, color = AppColors.TextPrimary, modifier = Modifier.weight(1f))
            Text(Fmt.dateTime(event.triggeredAt), style = MaterialTheme.typography.labelSmall, color = AppColors.TextSecondary)
        }
        Text(event.message, style = MaterialTheme.typography.bodySmall, color = AppColors.TextSecondary)
        if (type != null) {
            Text(type.title, style = MaterialTheme.typography.labelSmall, color = AppColors.Primary)
        }
    }
}
