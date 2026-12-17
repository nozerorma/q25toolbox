package com.kgr.q25toolbox.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.modules.hotfix.HotfixController
import com.kgr.q25toolbox.modules.hotfix.HotfixId
import com.kgr.q25toolbox.modules.hotfix.ProxFixConfig
import com.kgr.q25toolbox.modules.hotfix.ProxFixState
import com.kgr.q25toolbox.modules.hotfix.ProxLiveStatus
import com.kgr.q25toolbox.modules.hotfix.ProximityFixController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Reusable card group for enabling/reverting the Q25 adaptive raw-ADC proximity proxy HAL,
 * monitoring live ADC / baseline / threshold readings, and tuning trigger/release sensitivity
 * in real time without restarting the HAL.
 */
@Composable
fun ProximityCalibrationSection(
    onHalRestarted: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var fixState by remember { mutableStateOf(ProxFixState()) }
    var busy by remember { mutableStateOf(false) }
    var config by remember { mutableStateOf(ProxFixConfig.BALANCED) }
    var draft by remember { mutableStateOf(ProxFixConfig.BALANCED) }
    var liveStatus by remember { mutableStateOf<ProxLiveStatus?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    suspend fun refreshState() {
        val (s, c) = withContext(Dispatchers.IO) {
            ProximityFixController.inspect() to ProximityFixController.readConfig(context)
        }
        fixState = s
        config = c
        draft = c
    }

    LaunchedEffect(Unit) {
        refreshState()
    }

    // Poll live telemetry (~300 ms) while the proxy HAL is loaded.
    LaunchedEffect(fixState.liveLoaded) {
        if (!fixState.liveLoaded) {
            liveStatus = null
            return@LaunchedEffect
        }
        while (true) {
            val status = withContext(Dispatchers.IO) { ProximityFixController.readLiveStatus() }
            liveStatus = status
            delay(300)
        }
    }

    if (!fixState.supported && !fixState.liveLoaded) return

    // 1. Proxy HAL Fix Toggle Card
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = stringResource(R.string.hotfix_prox_fix_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            fixState.standaloneModuleInstalled && !fixState.toolboxApplied ->
                                stringResource(R.string.hotfix_prox_fix_ksu_active)
                            fixState.liveLoaded ->
                                stringResource(R.string.hotfix_prox_fix_live_active)
                            else ->
                                stringResource(R.string.hotfix_prox_fix_inactive)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (fixState.liveLoaded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val ksuOwns = fixState.standaloneModuleInstalled && !fixState.toolboxApplied
                Switch(
                    checked = fixState.liveLoaded,
                    enabled = !busy && !ksuOwns,
                    onCheckedChange = { enable ->
                        busy = true
                        statusMessage = null
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                HotfixController.toggleHotfix(context, HotfixId.PROXIMITY_FIX, enable)
                            }
                            refreshState()
                            busy = false
                            onHalRestarted()
                            if (!ok) {
                                statusMessage = context.getString(R.string.hotfix_operation_failed)
                            }
                        }
                    }
                )
            }

            Text(
                text = stringResource(R.string.hotfix_prox_fix_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }

    // 2. Live ADC Telemetry & Calibration Sliders (visible whenever proxy HAL is active)
    AnimatedVisibility(visible = fixState.liveLoaded) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Live raw ADC readout
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.prox_adc_title),
                        style = MaterialTheme.typography.titleMedium,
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
                }
            }

            // Live Threshold Tuning Card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.prox_tuning_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.prox_tuning_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    fun commitConfig(next: ProxFixConfig) {
                        val clamped = next.clamped()
                        draft = clamped
                        config = clamped
                        scope.launch(Dispatchers.IO) {
                            ProximityFixController.saveConfig(context, clamped)
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = draft == ProxFixConfig.SENSITIVE,
                            onClick = { commitConfig(ProxFixConfig.SENSITIVE) },
                            enabled = !busy,
                            label = { Text(stringResource(R.string.prox_preset_sensitive)) }
                        )
                        FilterChip(
                            selected = draft == ProxFixConfig.BALANCED,
                            onClick = { commitConfig(ProxFixConfig.BALANCED) },
                            enabled = !busy,
                            label = { Text(stringResource(R.string.prox_preset_balanced)) }
                        )
                        FilterChip(
                            selected = draft == ProxFixConfig.CONSERVATIVE,
                            onClick = { commitConfig(ProxFixConfig.CONSERVATIVE) },
                            enabled = !busy,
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
                        enabled = !busy,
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
                        enabled = !busy,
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
                        enabled = !busy,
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
                        enabled = !busy,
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
                            enabled = !busy && !draft.isDefault()
                        ) {
                            Text(stringResource(R.string.prox_reset_defaults))
                        }
                    }
                }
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
