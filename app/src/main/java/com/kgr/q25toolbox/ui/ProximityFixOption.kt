package com.kgr.q25toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.modules.ProximitySensorController
import com.kgr.q25toolbox.modules.hotfix.ProxFixConfig
import com.kgr.q25toolbox.modules.hotfix.ProxLiveStatus
import com.kgr.q25toolbox.modules.hotfix.ProximityFixController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Options of the proximity HAL fix, shown inside its card in Advanced settings while the proxy HAL is running: what the
 * sensor reports to Android, the raw ADC readings behind it, and the trigger/release thresholds, which the HAL re-reads
 * on its own.
 */
@Composable
fun ProximityFixOption() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var draft by remember { mutableStateOf(ProxFixConfig.BALANCED) }
    var liveStatus by remember { mutableStateOf<ProxLiveStatus?>(null) }
    val sensorFlow = remember(context) { ProximitySensorController.observeSensor(context) }
    val sensor by sensorFlow.collectAsStateWithLifecycle(initialValue = ProximitySensorController.SensorData())

    LaunchedEffect(Unit) {
        draft = withContext(Dispatchers.IO) { ProximityFixController.readConfig(context) }
        // A stopped activity keeps its composition, so without this the root poll runs on in the background.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                liveStatus = withContext(Dispatchers.IO) { ProximityFixController.readLiveStatus() }
                delay(300)
            }
        }
    }

    fun commitConfig(next: ProxFixConfig) {
        val clamped = next.clamped()
        draft = clamped
        scope.launch(Dispatchers.IO) { ProximityFixController.saveConfig(context, clamped) }
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        if (sensor.isAvailable) {
            Text(
                text = stringResource(if (sensor.isNear) R.string.prox_state_near else R.string.prox_state_far),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (sensor.isNear) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
        Text(
            text = stringResource(R.string.prox_adc_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )

        val live = liveStatus
        if (live == null || !live.active) {
            Text(
                text = stringResource(R.string.prox_adc_waiting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val delta = (live.raw - live.baseline).coerceAtLeast(0)
            val span = (live.nearThresh - live.baseline).coerceAtLeast(1)
            val progress = (delta.toFloat() / span.toFloat()).coerceIn(0f, 1f)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.prox_adc_raw, live.raw),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.prox_adc_baseline, live.baseline),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LinearProgressIndicator(
                progress = { progress },
                color = if (live.isNear) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.prox_adc_thresholds, live.nearThresh, live.farThresh),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(R.string.prox_adc_peak, live.peak),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
            text = stringResource(R.string.prox_tuning_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = stringResource(R.string.prox_tuning_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = draft == ProxFixConfig.SENSITIVE,
                onClick = { commitConfig(ProxFixConfig.SENSITIVE) },
                enabled = true,
                label = { Text(stringResource(R.string.prox_preset_sensitive)) }
            )
            FilterChip(
                selected = draft == ProxFixConfig.BALANCED,
                onClick = { commitConfig(ProxFixConfig.BALANCED) },
                enabled = true,
                label = { Text(stringResource(R.string.prox_preset_balanced)) }
            )
            FilterChip(
                selected = draft == ProxFixConfig.CONSERVATIVE,
                onClick = { commitConfig(ProxFixConfig.CONSERVATIVE) },
                enabled = true,
                label = { Text(stringResource(R.string.prox_preset_conservative)) }
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

        ProxSliderRow(
            label = stringResource(R.string.prox_slider_near_delta),
            valueText = "${draft.nearDelta}",
            value = draft.nearDelta.toFloat(),
            valueRange = 150f..1500f,
            steps = 53,
            enabled = true,
            onValueChange = { v ->
                val snapped = (v / 25f).roundToInt() * 25
                draft = draft.copy(nearDelta = snapped).clamped()
            },
            onCommit = { commitConfig(draft) }
        )

        ProxSliderRow(
            label = stringResource(R.string.prox_slider_far_delta),
            valueText = "${draft.farDelta}",
            value = draft.farDelta.toFloat(),
            valueRange = 50f..1200f,
            steps = 56,
            enabled = true,
            onValueChange = { v ->
                val snapped = (v / 20f).roundToInt() * 20
                draft = draft.copy(farDelta = snapped).clamped()
            },
            onCommit = { commitConfig(draft) }
        )

        ProxSliderRow(
            label = stringResource(R.string.prox_slider_drop_min),
            valueText = "${draft.releaseDropMin}",
            value = draft.releaseDropMin.toFloat(),
            valueRange = 100f..1000f,
            steps = 44,
            enabled = true,
            onValueChange = { v ->
                val snapped = (v / 20f).roundToInt() * 20
                draft = draft.copy(releaseDropMin = snapped).clamped()
            },
            onCommit = { commitConfig(draft) }
        )

        ProxSliderRow(
            label = stringResource(R.string.prox_slider_drop_pct),
            valueText = "${draft.releaseDropPct}%",
            value = draft.releaseDropPct.toFloat(),
            valueRange = 20f..80f,
            steps = 11,
            enabled = true,
            onValueChange = { v ->
                val snapped = (v / 5f).roundToInt() * 5
                draft = draft.copy(releaseDropPct = snapped).clamped()
            },
            onCommit = { commitConfig(draft) }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(
                onClick = { commitConfig(ProxFixConfig.BALANCED) },
                enabled = !draft.isDefault()
            ) {
                Text(stringResource(R.string.prox_reset_defaults))
            }
        }
    }
}

@Composable
private fun ProxSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onCommit: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodySmall)
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onCommit,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled
        )
    }
}
