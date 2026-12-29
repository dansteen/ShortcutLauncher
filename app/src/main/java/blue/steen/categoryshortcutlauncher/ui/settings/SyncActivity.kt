package blue.steen.categoryshortcutlauncher.ui.settings

import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.sync.DropboxException
import blue.steen.categoryshortcutlauncher.sync.SyncConflict
import blue.steen.categoryshortcutlauncher.sync.SyncManager
import blue.steen.categoryshortcutlauncher.sync.SyncResolution
import blue.steen.categoryshortcutlauncher.sync.SyncResult
import blue.steen.categoryshortcutlauncher.sync.SyncSection
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.launch

/**
 * Settings sync through Dropbox: connect an account, choose which
 * sections this device takes part in, and sync on demand.
 */
class SyncActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SyncScreen()
                }
            }
        }
    }

    @Composable
    private fun SyncScreen() {
        val manager = remember { SyncManager.get(this) }
        val dropbox = manager.dropbox
        val scope = rememberCoroutineScope()
        val enabled by manager.enabledSections.collectAsState()
        val status by manager.lastStatus.collectAsState()

        var connected by remember { mutableStateOf(dropbox.connected) }
        var awaitingCode by remember { mutableStateOf(dropbox.authorizationPending) }
        var code by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        // Conflicts still to be asked about, and the answers so far.
        var pending by remember { mutableStateOf<List<SyncConflict>>(emptyList()) }
        var answers by remember { mutableStateOf<Map<SyncSection, SyncResolution>>(emptyMap()) }

        fun runSync(resolutions: Map<SyncSection, SyncResolution>) {
            busy = true
            scope.launch {
                when (val result = manager.sync(resolutions)) {
                    is SyncResult.NeedsResolution -> {
                        answers = resolutions
                        pending = result.conflicts
                    }
                    is SyncResult.Done, is SyncResult.Failed -> Unit
                }
                connected = dropbox.connected
                busy = false
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text("Sync", style = MaterialTheme.typography.titleLarge)
            Text(
                "Keep shortcuts and layout the same across your devices, through your Dropbox.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(bottom = 16.dp)
            )

            when {
                !dropbox.configured -> Text(
                    "This build has no Dropbox app key, so sync is unavailable.",
                    style = MaterialTheme.typography.bodyMedium
                )

                !connected -> {
                    Text(
                        "1. Open Dropbox and allow access. It only reaches the app's own folder.\n" +
                            "2. Dropbox shows a code — copy it, come back, and paste it below.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, dropbox.beginAuthorization()))
                        }.onFailure {
                            Toast.makeText(this@SyncActivity, "No browser to open Dropbox with", Toast.LENGTH_LONG).show()
                        }
                        awaitingCode = true
                    }) {
                        Text(if (awaitingCode) "Open Dropbox again" else "Connect Dropbox")
                    }
                    if (awaitingCode) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text("Code from Dropbox") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                        )
                        Button(
                            enabled = code.isNotBlank() && !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        dropbox.finishAuthorization(code)
                                        code = ""
                                        awaitingCode = false
                                        connected = true
                                    } catch (e: DropboxException) {
                                        Toast.makeText(this@SyncActivity, e.message, Toast.LENGTH_LONG).show()
                                    }
                                    busy = false
                                }
                            },
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text("Finish connecting")
                        }
                    }
                }

                else -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Connected to Dropbox", style = MaterialTheme.typography.bodyLarge)
                            dropbox.accountLabel?.let {
                                Text(
                                    it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                        TextButton(enabled = !busy, onClick = {
                            dropbox.disconnect()
                            manager.resetState()
                            connected = false
                            awaitingCode = false
                        }) {
                            Text("Disconnect")
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    Text("What this device syncs", style = MaterialTheme.typography.titleMedium)
                    SyncSection.entries.forEach { section ->
                        val available = section != SyncSection.CIRCLES || SyncSection.SHORTCUTS in enabled
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(section.title, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    section.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                            Switch(
                                checked = section in enabled,
                                enabled = available && !busy,
                                onCheckedChange = { manager.setSectionEnabled(section, it) }
                            )
                        }
                    }
                    Text(
                        "Before a section here is replaced, this device's copy is saved " +
                            "to the backups folder next to the sync file in Dropbox.\n\n" +
                            "Never synced: where the gesture handles, arc strips and section " +
                            "rail sit, sizes, behavior toggles, and wallpaper. Those stay " +
                            "as set on each device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 4.dp)
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Button(
                            enabled = !busy && enabled.isNotEmpty(),
                            onClick = { runSync(emptyMap()) }
                        ) {
                            Text("Sync now")
                        }
                        if (busy) CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                    status?.let { text ->
                        val time = manager.lastSyncTime
                        Text(
                            text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        if (time > 0) {
                            Text(
                                "Last synced " + DateUtils.getRelativeTimeSpanString(
                                    time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }
        }

        // One question per section that changed on both sides; the sync
        // re-runs with the answers once the last one is given.
        pending.firstOrNull()?.let { conflict ->
            fun answer(resolution: SyncResolution) {
                val next = answers + (conflict.section to resolution)
                val rest = pending.drop(1)
                answers = next
                pending = rest
                if (rest.isEmpty()) runSync(next)
            }
            val whenText = if (conflict.remoteUpdatedAt > 0) {
                DateUtils.getRelativeTimeSpanString(
                    conflict.remoteUpdatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                ).toString()
            } else {
                "earlier"
            }
            AlertDialog(
                onDismissRequest = {
                    pending = emptyList()
                    answers = emptyMap()
                },
                title = { Text(conflict.section.title) },
                text = {
                    Text(
                        "This device and Dropbox both have their own version " +
                            "(Dropbox's is from ${conflict.remoteDevice}, $whenText). " +
                            "Which one should every device use? The other is replaced."
                    )
                },
                confirmButton = {
                    TextButton(onClick = { answer(SyncResolution.KEEP_THIS_DEVICE) }) {
                        Text("This device's")
                    }
                },
                dismissButton = {
                    OutlinedButton(onClick = { answer(SyncResolution.USE_DROPBOX) }) {
                        Text("Dropbox's")
                    }
                }
            )
        }
    }
}
