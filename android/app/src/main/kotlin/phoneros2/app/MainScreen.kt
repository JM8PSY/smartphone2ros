package phoneros2.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import phoneros2.ros.LinkState

@Composable
fun PhoneTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val colors = when {
        android.os.Build.VERSION.SDK_INT < 31 -> MaterialTheme.colorScheme
        isSystemInDarkTheme() -> dynamicDarkColorScheme(context)
        else -> dynamicLightColorScheme(context)
    }
    MaterialTheme(colorScheme = colors) { Surface(Modifier.fillMaxSize(), content = content) }
}

@Composable
fun MainScreen(
    settings: Settings,
    status: ServiceStatus,
    onSettingsChange: (Settings) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    Column(
        Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusCard(status)
        val problems = settings.problems()
        OutlinedTextField(
            value = settings.router,
            onValueChange = { onSettingsChange(settings.copy(router = it.trim())) },
            label = { Text("PCのルータ") },
            placeholder = { Text("tcp/192.168.1.10:7447") },
            supportingText = { problems.firstOrNull()?.let { Text(it) } },
            isError = settings.router.isNotEmpty() && problems.isNotEmpty(),
            singleLine = true,
            enabled = !status.running,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth())
        if (status.running) {
            Button(onStop, Modifier.fillMaxWidth()) { Text("停止") }
        } else {
            Button(onStart, Modifier.fillMaxWidth(), enabled = problems.isEmpty()) { Text("開始") }
        }
    }
}

@Composable
private fun StatusCard(status: ServiceStatus) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(status.link.describe(), style = MaterialTheme.typography.titleMedium)
            (status.link as? LinkState.Retrying)?.let {
                Text(it.reason, style = MaterialTheme.typography.bodySmall)
            }
            status.problems.forEach {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
