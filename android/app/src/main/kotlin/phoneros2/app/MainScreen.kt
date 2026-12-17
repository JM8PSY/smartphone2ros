package phoneros2.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import phoneros2.ros.LinkState
import phoneros2.sensors.TopicMonitor
import phoneros2.sensors.TopicReport
import java.util.Locale

@Composable
fun PhoneTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = if (isSystemInDarkTheme()) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun MainScreen(
    settings: Settings,
    status: ServiceStatus,
    onSettingsChange: (Settings) -> Unit,
    onScan: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val problems = settings.problems()
    Scaffold(
        Modifier.fillMaxSize(),
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.navigationBarsPadding().padding(16.dp)) {
                    if (!status.running) problems.forEach { ErrorText(it) }
                    if (status.running) {
                        Button(onStop, Modifier.fillMaxWidth()) { Text("停止") }
                    } else {
                        Button(onStart, Modifier.fillMaxWidth(), enabled = problems.isEmpty()) { Text("開始") }
                    }
                }
            }
        },
    ) { insets ->
        Column(
            Modifier.padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (status.displayText.isNotEmpty()) {
                Text(status.displayText, style = MaterialTheme.typography.displayMedium)
            }
            StatusCard(status)
            if (status.running) {
                TopicList()
                Text("設定を変えるには、いったん停止してください。", style = MaterialTheme.typography.bodySmall)
            } else {
                SettingsForm(settings, onSettingsChange, onScan)
            }
            BatteryOptimizationHint(settings.autoStart, onOpenBatterySettings)
        }
    }
}

@Composable
private fun StatusCard(status: ServiceStatus) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(status.link.describe(), style = MaterialTheme.typography.titleMedium)
            (status.link as? LinkState.Retrying)?.let { Text(it.reason.substringBefore("  at /"), style = MaterialTheme.typography.bodySmall) }
            status.problems.forEach { ErrorText(it) }
        }
    }
}

@Composable
internal fun ErrorText(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)

/** 送っているトピックと、そのレート（数秒の平均を1秒ごとに更新する）。画面が見えている間だけ測る。 */
@Composable
private fun TopicList() {
    var reports by remember { mutableStateOf(emptyList<TopicReport>()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var monitor = TopicMonitor()
            var key = -1
            while (true) {
                val current = PhoneService.runtimeKey()
                if (current != key) {
                    monitor = TopicMonitor()
                    key = current
                }
                reports = monitor.update(System.nanoTime(), PhoneService.topicStats())
                delay(1000)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        reports.forEach { report ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    report.topic, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                Text(
                    String.format(Locale.ROOT, "%.1f Hz", report.rateHz),
                    style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            }
            if (report.newlyDropped > 0) ErrorText("${report.newlyDropped}件を捨てました")
            HorizontalDivider()
        }
    }
}

/** 最適化の対象だと、長く動かすうちに止められることがある。自動起動を使うなら、なおさら外しておきたい。 */
@Composable
private fun BatteryOptimizationHint(autoStart: Boolean, onOpen: () -> Unit) {
    val context = LocalContext.current
    var ignoring by remember { mutableStateOf(true) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { // 設定から戻ってきたときにも見直す
            ignoring = context.getSystemService(android.os.PowerManager::class.java)
                .isIgnoringBatteryOptimizations(context.packageName)
        }
    }
    if (ignoring) return
    Column {
        Text(
            if (autoStart) "自動起動を確実にするため、このアプリを電池の最適化の対象から外してください。"
            else "長時間動かすなら、このアプリを電池の最適化の対象から外してください。",
            style = MaterialTheme.typography.bodySmall)
        TextButton(onOpen) { Text("電池の最適化の設定を開く") }
    }
}
