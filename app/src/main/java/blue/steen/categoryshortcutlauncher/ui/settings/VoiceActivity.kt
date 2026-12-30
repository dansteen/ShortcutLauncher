package blue.steen.categoryshortcutlauncher.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.keys.openAccessibilityServiceSettings
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import blue.steen.categoryshortcutlauncher.voice.VoiceModel
import blue.steen.categoryshortcutlauncher.voice.VoiceSettings

/**
 * Voice control setup: the two service keys, which Claude model chooses
 * the steps, the microphone permission, and where the talk button sits.
 */
class VoiceActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    VoiceScreen()
                }
            }
        }
    }

    @Composable
    private fun VoiceScreen() {
        val settings = remember { VoiceSettings.get(this) }
        val config by settings.config.collectAsState()
        var micGranted by remember {
            mutableStateOf(
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            )
        }
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            micGranted = it
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text("Voice control", style = MaterialTheme.typography.titleLarge)
            Text(
                "Hold the talk button and say what to do with what is on screen. " +
                    "It works in the real apps while you speak and stops before sending anything. " +
                    "Tap the button to stop.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 12.dp)
            )

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("Show the talk button", modifier = Modifier.weight(1f))
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { on -> settings.update { it.copy(enabled = on) } }
                )
            }
            if (config.enabled && !config.ready) {
                Text(
                    "The button appears once both keys below are filled in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text("Microphone", style = MaterialTheme.typography.titleMedium)
            if (micGranted) {
                Text("Allowed. It records only while the button is held.", style = MaterialTheme.typography.bodySmall)
            } else {
                Button(onClick = { askMic.launch(Manifest.permission.RECORD_AUDIO) }) {
                    Text("Allow microphone")
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text("Service keys", style = MaterialTheme.typography.titleMedium)
            Text(
                "Stored only on this device. Speech goes to Deepgram to be transcribed; " +
                    "the transcript and the text of the screen you are on go to Anthropic to choose each step.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            KeyField("Anthropic API key", config.anthropicKey) { value ->
                settings.update { it.copy(anthropicKey = value) }
            }
            KeyField("Deepgram API key", config.deepgramKey) { value ->
                settings.update { it.copy(deepgramKey = value) }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text("Model", style = MaterialTheme.typography.titleMedium)
            Text(
                "Each step shows how long it took, so you can compare.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            VoiceModel.entries.forEach { model ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { settings.update { it.copy(model = model) } }
                ) {
                    RadioButton(
                        selected = config.model == model,
                        onClick = { settings.update { it.copy(model = model) } }
                    )
                    Column {
                        Text(model.title)
                        Text(
                            model.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text("Talk button position", style = MaterialTheme.typography.titleMedium)
            SliderGrid(
                listOf(
                    SliderSpec("Across", config.buttonXPercent.toFloat(), 0f..100f) { v ->
                        settings.update { it.copy(buttonXPercent = v.toInt()) }
                    },
                    SliderSpec("Down", config.buttonYPercent.toFloat(), 0f..100f) { v ->
                        settings.update { it.copy(buttonYPercent = v.toInt()) }
                    }
                )
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text(
                "Voice control runs inside the launcher's accessibility service. After this update " +
                    "the service may need to be switched off and on again before it can read other apps' screens.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            Button(
                onClick = { openAccessibilityServiceSettings(this@VoiceActivity) },
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Text("Open accessibility settings")
            }
        }
    }

    @Composable
    private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        )
    }
}
