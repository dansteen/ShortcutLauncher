package blue.steen.categoryshortcutlauncher.console

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.ui.SettingsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Quick console overlay (Blue Line Console-style): a translucent activity
 * with one input that launches apps/pinned shortcuts by name, evaluates math
 * expressions, converts units, and looks up timezones. Openable from the home
 * menu or bound to a key combo (fired by the accessibility service from any
 * app). Escape or a tap outside closes it.
 */
class ConsoleActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SettingsTheme {
                ConsoleScreen()
            }
        }
    }

    private fun copyToClipboard(text: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("console", text))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    @Composable
    private fun ConsoleScreen() {
        val repository = remember { LauncherRepository.get(this) }
        val items by produceState(emptyList<ItemEntity>()) {
            value = withContext(Dispatchers.IO) {
                blue.steen.categoryshortcutlauncher.data.LauncherDatabase
                    .get(this@ConsoleActivity).launcherDao().getItems()
                    .filter { it.kind == ItemKind.APP || it.kind == ItemKind.SHORTCUT }
                    .sortedBy { it.label.lowercase() }
            }
        }

        var query by remember { mutableStateOf("") }
        val trimmed = query.trim()
        val answers = remember(trimmed) { ConsoleEngine.evaluate(trimmed) }
        val matches = remember(trimmed, items) {
            if (trimmed.isEmpty()) emptyList() else {
                val starts = items.filter { it.label.startsWith(trimmed, ignoreCase = true) }
                val contains = items.filter {
                    !it.label.startsWith(trimmed, ignoreCase = true) &&
                        it.label.contains(trimmed, ignoreCase = true)
                }
                (starts + contains).take(8)
            }
        }

        fun launch(item: ItemEntity) {
            val error = repository.inventory.launch(item)
            if (error != null) {
                Toast.makeText(this, error, Toast.LENGTH_SHORT).show()
            } else {
                finish()
            }
        }

        val focusRequester = remember { FocusRequester() }

        // Scrim: tap anywhere outside the card to dismiss.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { finish() }
                .statusBarsPadding()
                .padding(top = 48.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth(0.9f)
                    // Consume clicks so the scrim doesn't dismiss.
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        placeholder = { Text("App, math, \"5 km to mi\", \"time in tokyo\"…") },
                        modifier = Modifier
                            .fillMaxWidth()
                            // Handlers must precede the focus target.
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.Escape -> {
                                        finish()
                                        true
                                    }
                                    Key.Enter, Key.NumPadEnter -> {
                                        matches.firstOrNull()?.let { launch(it) }
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .focusRequester(focusRequester)
                    )
                    LaunchedEffect(Unit) { focusRequester.requestFocus() }

                    if (answers.isNotEmpty() || matches.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier
                                .heightIn(max = 420.dp)
                                .padding(top = 8.dp)
                        ) {
                            items(answers) { answer ->
                                AnswerRow(answer)
                            }
                            items(matches, key = { it.id }) { item ->
                                ItemRow(item, onClick = { launch(item) })
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun AnswerRow(answer: ConsoleAnswer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { copyToClipboard(answer.title) }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(answer.title, style = MaterialTheme.typography.headlineSmall)
            Text(
                answer.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }

    @Composable
    private fun ItemRow(item: ItemEntity, onClick: () -> Unit) {
        val repository = remember { LauncherRepository.get(this) }
        val icon by produceState<ImageBitmap?>(null, item.id) {
            value = withContext(Dispatchers.IO) { repository.inventory.iconFor(item) }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val bitmap = icon
            if (bitmap != null) {
                Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(36.dp))
            } else {
                Box(modifier = Modifier.size(36.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                item.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
