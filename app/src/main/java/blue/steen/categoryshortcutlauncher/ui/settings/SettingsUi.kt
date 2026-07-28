package blue.steen.categoryshortcutlauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** One labeled slider in a [SliderGrid]. */
class SliderSpec(
    val label: String,
    val value: Float,
    val range: ClosedFloatingPointRange<Float>,
    val onChange: (Float) -> Unit
)

/**
 * Labeled sliders in as many columns as the width comfortably fits: one
 * wide row on a tablet, two columns (or one) on a phone. Keeps every
 * slider usable instead of splitting the row width N ways regardless.
 */
@Composable
fun SliderGrid(specs: List<SliderSpec>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val columns = (maxWidth / 200.dp).toInt().coerceIn(1, specs.size.coerceAtLeast(1))
        Column {
            specs.chunked(columns).forEach { row ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    row.forEach { spec ->
                        Column(modifier = Modifier.weight(1f)) {
                            Text(spec.label, style = MaterialTheme.typography.bodyMedium)
                            Slider(
                                value = spec.value,
                                onValueChange = spec.onChange,
                                valueRange = spec.range
                            )
                        }
                    }
                    repeat(columns - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}
