package blue.steen.categoryshortcutlauncher.ui.settings

import android.Manifest
import android.content.Intent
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.core.content.FileProvider
import blue.steen.categoryshortcutlauncher.sync.DropboxConflictException
import blue.steen.categoryshortcutlauncher.sync.SyncManager
import blue.steen.categoryshortcutlauncher.voice.VoiceLogStore
import blue.steen.categoryshortcutlauncher.voice.VoiceLogSummary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
                "Tap the talk button and say what to do with what is on screen; tap again when you " +
                    "have finished speaking. It works in the real apps while you speak and stops " +
                    "before sending anything. Press and hold the button to stop and dismiss it, " +
                    "or drag it to move it.",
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
                Text("Allowed. It records only from your tap until you tap again, or after 20 seconds of silence.", style = MaterialTheme.typography.bodySmall)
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

            Text("Names I use", style = MaterialTheme.typography.titleMedium)
            Text(
                "People, accounts, sites and products you say often, one per line. They help the speech " +
                    "service hear them correctly and are sent with each instruction, like the list of your apps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            var names by remember { mutableStateOf(settings.manualNames()) }
            OutlinedTextField(
                value = names,
                onValueChange = {
                    names = it
                    settings.setManualNames(it)
                },
                label = { Text("Names") },
                minLines = 2,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
            )
            var learned by remember { mutableStateOf(settings.learnedNames()) }
            Text(
                if (learned.isEmpty()) "Names picked up from finished instructions will show here."
                else "Picked up from use: " + learned.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )
            if (learned.isNotEmpty()) {
                TextButton(onClick = {
                    settings.forgetLearnedNames()
                    learned = emptyList()
                }) { Text("Forget picked-up names") }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Text("What it has learned about apps", style = MaterialTheme.typography.titleMedium)
            Text(
                "Short notes Claude leaves itself about how an app behaves, so it doesn't work the same thing " +
                    "out twice. They stay on this phone and are sent with each instruction.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
            var appNotes by remember { mutableStateOf(settings.appNotes()) }
            if (appNotes.isEmpty()) {
                Text(
                    "Nothing yet.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            appNotes.groupBy({ it.first }, { it.second }).forEach { (app, notes) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app, style = MaterialTheme.typography.bodyMedium)
                        notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    }
                    TextButton(onClick = {
                        settings.forgetAppNotes(app)
                        appNotes = settings.appNotes()
                    }) { Text("Forget") }
                }
            }
            if (appNotes.isNotEmpty()) {
                TextButton(onClick = {
                    settings.forgetAppNotes()
                    appNotes = emptyList()
                }) { Text("Forget all app notes") }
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

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Skip thinking (Haiku only)")
                    Text(
                        "Chooses each step without reasoning first. Faster, possibly less careful; " +
                            "compare the two with session recordings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                Switch(
                    checked = config.skipThinking,
                    enabled = config.model == VoiceModel.HAIKU,
                    onCheckedChange = { on -> settings.update { it.copy(skipThinking = on) } }
                )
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

            Recordings(config.recordSessions) { on -> settings.update { it.copy(recordSessions = on) } }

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
    private fun Recordings(recording: Boolean, onToggle: (Boolean) -> Unit) {
        val store = remember { VoiceLogStore(this) }
        val scope = rememberCoroutineScope()
        var sessions by remember { mutableStateOf(emptyList<VoiceLogSummary>()) }
        var status by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var refresh by remember { mutableStateOf(0) }
        LaunchedEffect(refresh) {
            sessions = withContext(Dispatchers.IO) { store.list() }
        }

        Text("Session recordings", style = MaterialTheme.typography.titleMedium)
        Text(
            "For debugging. Each session is saved with its timings, what you said, and the text of " +
                "every screen it read, which can include private content. Recordings stay on this " +
                "device until you upload or share them; the newest ${VoiceLogStore.KEEP} are kept. " +
                "API keys are never saved.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Record sessions", modifier = Modifier.weight(1f))
            Switch(checked = recording, onCheckedChange = onToggle)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !busy && sessions.isNotEmpty(),
                onClick = {
                    busy = true
                    status = "Uploading…"
                    scope.launch {
                        status = uploadAll(store, sessions)
                        busy = false
                        refresh++
                    }
                }
            ) { Text("Upload to Dropbox") }
            TextButton(onClick = { refresh++ }, modifier = Modifier.padding(start = 8.dp)) { Text("Refresh") }
            TextButton(
                enabled = !busy && sessions.isNotEmpty(),
                onClick = {
                    store.deleteAll()
                    status = "Deleted."
                    refresh++
                }
            ) { Text("Delete all") }
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
        if (sessions.isEmpty()) {
            Text(
                "No recordings yet.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        val clock = remember { SimpleDateFormat("d MMM HH:mm:ss", Locale.getDefault()) }
        sessions.forEach { session ->
            Column(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(
                    clock.format(Date(session.startedAt)) +
                        " · ${session.steps} steps · ${seconds(session.totalMs)}" +
                        if (store.isUploaded(session.file)) " · uploaded" else "",
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    session.said.ifBlank { "(nothing heard)" },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3
                )
                val parts = session.parts.map { (label, ms) -> "$label ${seconds(ms)}" } +
                    listOfNotNull(session.speechLagMs?.let { "text trails speech by ${seconds(it)}" })
                if (parts.isNotEmpty()) {
                    Text(
                        parts.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
                OutlinedButton(onClick = { share(session) }, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Share")
                }
            }
        }
    }

    private fun seconds(ms: Long): String = "%.1fs".format(ms / 1000.0)

    /** Sends every recording not yet uploaded to the app's Dropbox folder. Returns what to tell the user. */
    private suspend fun uploadAll(store: VoiceLogStore, sessions: List<VoiceLogSummary>): String {
        val dropbox = SyncManager.get(this).dropbox
        if (!dropbox.connected) return "Connect Dropbox first, in Settings → Sync."
        val waiting = sessions.map { it.file }.filterNot { store.isUploaded(it) }
        if (waiting.isEmpty()) return "Everything is already uploaded."
        var sent = 0
        for (file in waiting) {
            try {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                dropbox.upload("${VoiceLogStore.DROPBOX_DIR}/${file.name}", bytes, null)
                store.markUploaded(file)
                sent++
            } catch (e: DropboxConflictException) {
                // Already there from an earlier upload.
                store.markUploaded(file)
            } catch (e: Exception) {
                return "Uploaded $sent of ${waiting.size}, then: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        return "Uploaded $sent to the Dropbox app folder, under voice-logs."
    }

    private fun share(session: VoiceLogSummary) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", session.file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/json")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Share recording"))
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
