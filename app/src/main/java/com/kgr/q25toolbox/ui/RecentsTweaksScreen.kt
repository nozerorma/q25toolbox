package com.kgr.q25toolbox.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.modules.SlimRecentsController
import androidx.compose.ui.res.stringArrayResource
import android.view.WindowManager
import android.os.Build
import com.kgr.q25toolbox.service.Q25AccessibilityService
import com.kgr.q25toolbox.service.isQ25AccessibilityServiceEnabled
import com.kgr.q25toolbox.modules.GestureSettings
import com.kgr.q25toolbox.modules.KeyboardShortcutsController
import android.content.Context
import com.kgr.q25toolbox.modules.RecentsTweaksController
import com.kgr.q25toolbox.modules.RecentsTweaksController.LayoutMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RecentsTweaksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(LayoutMode.STOCK) }
    var serviceEnabled by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { serviceEnabled = isQ25AccessibilityServiceEnabled(context) }

    // Reads the saved choice (root); also used after any change.
    fun refresh() {
        scope.launch(Dispatchers.IO) {
            val m = RecentsTweaksController.getLayoutMode()
            withContext(Dispatchers.Main) { mode = m }
        }
    }
    LaunchedEffect(Unit) { refresh() }

    fun setModeAsync(newMode: LayoutMode) {
        mode = newMode
        scope.launch(Dispatchers.IO) {
            // Stores the choice and remaps the physical Recents key exactly when one of our overlays is what will open.
            RecentsTweaksController.applyMode(context, newMode)
            refresh()
        }
    }

    ScreenScaffold(
        title = stringResource(R.string.title_recents_tweaks),
        onBack = onBack
    ) {
        Text(
            stringResource(R.string.recents_intro),
            style = MaterialTheme.typography.bodySmall
        )
        // One of our own windows will open (needs the accessibility service and the remapped Recents key).
        if (mode.isOverlay) AccessibilityServiceBanner(serviceEnabled)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    stringResource(R.string.recents_layout_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stringResource(R.string.recents_layout_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                listOf(
                    LayoutMode.STOCK to R.string.recents_mode_stock,
                    LayoutMode.SLIM_LIST to R.string.recents_mode_slim,
                    LayoutMode.QUILT to R.string.recents_mode_quilt_standalone,
                    LayoutMode.GRID_OVERLAY to R.string.recents_mode_grid_standalone
                ).forEach { (value, labelRes) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { setModeAsync(value) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == value, onClick = { setModeAsync(value) })
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(labelRes), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        if (mode.isOverlay) {
            Text(
                stringResource(R.string.recents_overlay_trigger_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            KeepToolboxCard()
            OverlayAppearanceCard(mode)
        }

        OutlinedButton(
            onClick = { scope.launch(Dispatchers.IO) { RecentsTweaksController.restartSystemUi() } },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp)
        ) { Text(stringResource(R.string.recents_restart_systemui)) }

        var recentsConfig by remember {
            mutableStateOf(KeyboardShortcutsController.getShortcut(context, GestureSettings.Action.RECENTS))
        }
        var recordingRecentsKey by remember { mutableStateOf(false) }

        ActionShortcutCard(
            action = GestureSettings.Action.RECENTS,
            config = recentsConfig,
            onConfigChanged = {
                recentsConfig = it
                KeyboardShortcutsController.setShortcut(context, it)
            },
            onStartRecord = { recordingRecentsKey = true }
        )

        if (recordingRecentsKey) {
            KeyRecordDialog(
                actionName = stringResource(R.string.shortcut_action_recents),
                onDismiss = { recordingRecentsKey = false },
                onKeyRecorded = { kc, mods ->
                    val updated = recentsConfig.copy(enabled = true, keyCode = kc, modifiers = mods)
                    recentsConfig = updated
                    KeyboardShortcutsController.setShortcut(context, updated)
                    recordingRecentsKey = false
                },
                onClear = {
                    val updated = recentsConfig.copy(enabled = false, keyCode = 0, modifiers = 0)
                    recentsConfig = updated
                    KeyboardShortcutsController.setShortcut(context, updated)
                    recordingRecentsKey = false
                }
            )
        }

        DescriptionDivider()
        Text(
            stringResource(R.string.subtitle_recents_tweaks),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Whether Close all / dismissing Toolbox's own card may stop this app (stopping it switches its accessibility service off). */
@Composable
private fun KeepToolboxCard() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(Q25AccessibilityService.PREFS, Context.MODE_PRIVATE) }
    var keep by remember { mutableStateOf(SlimRecentsController.keepToolbox(prefs)) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.recents_keep_toolbox_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(R.string.recents_keep_toolbox_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = keep,
                onCheckedChange = {
                    keep = it
                    prefs.edit().putBoolean(SlimRecentsController.KEY_KEEP_TOOLBOX, it).apply()
                }
            )
        }
    }
}

/**
 * Look of the standalone overlays (Slim List / Quilt / Grid): background colour (dark or Material You),
 * opacity and blur. Saved straight to the shared prefs; the overlay reads them each time it opens.
 */
@Composable
private fun OverlayAppearanceCard(mode: LayoutMode) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(Q25AccessibilityService.PREFS, Context.MODE_PRIVATE) }
    var colorMode by remember { mutableStateOf(SlimRecentsController.scrimColorMode(prefs)) }
    var opacity by remember { mutableFloatStateOf(SlimRecentsController.scrimOpacityPercent(prefs).toFloat()) }
    var blur by remember { mutableFloatStateOf(SlimRecentsController.scrimBlurPercent(prefs).toFloat()) }
    var animPct by remember { mutableFloatStateOf(SlimRecentsController.animDurationPercent(prefs).toFloat()) }
    var gridCorner by remember { mutableFloatStateOf(SlimRecentsController.gridCornerDp(prefs).toFloat()) }
    var quiltCorner by remember { mutableFloatStateOf(SlimRecentsController.quiltCornerDp(prefs).toFloat()) }
    // Cross-window blur can be unavailable (battery saver, unsupported GPU path): say so instead of a dead slider.
    val blurSupported = remember {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).isCrossWindowBlurEnabled
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.recents_slim_appearance_section), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Text(stringResource(R.string.recents_slim_scrim_color), style = MaterialTheme.typography.bodyMedium)
            val labels = stringArrayResource(R.array.recents_slim_scrim_color_modes)
            listOf(0, 1).forEach { m ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable {
                        colorMode = m
                        prefs.edit().putInt(SlimRecentsController.KEY_SCRIM_COLOR_MODE, m).apply()
                    },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = colorMode == m, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    Text(labels.getOrElse(m) { "$m" }, style = MaterialTheme.typography.bodyMedium)
                }
            }

            AppearanceSlider(
                label = stringResource(R.string.recents_slim_scrim_opacity), value = opacity, range = 15f..100f,
                onChange = { opacity = it },
                onCommit = { prefs.edit().putInt(SlimRecentsController.KEY_SCRIM_OPACITY, opacity.toInt()).apply() }
            )
            AppearanceSlider(
                label = stringResource(R.string.recents_slim_scrim_blur), value = blur, range = 0f..100f,
                enabled = blurSupported,
                onChange = { blur = it },
                onCommit = { prefs.edit().putInt(SlimRecentsController.KEY_SCRIM_BLUR, blur.toInt()).apply() }
            )
            // Corner radius only applies to the tile layouts; the vertical list has its own fixed pills.
            if (mode == LayoutMode.GRID_OVERLAY) {
                AppearanceSlider(
                    label = stringResource(R.string.recents_slim_corner_grid), value = gridCorner,
                    range = 0f..SlimRecentsController.MAX_CORNER_DP.toFloat(), unit = " dp",
                    offLabel = stringResource(R.string.recents_slim_corner_square),
                    onChange = { gridCorner = it },
                    onCommit = { prefs.edit().putInt(SlimRecentsController.KEY_GRID_CORNER_DP, gridCorner.toInt()).apply() }
                )
            }
            if (mode == LayoutMode.QUILT) {
                AppearanceSlider(
                    label = stringResource(R.string.recents_slim_corner_quilt), value = quiltCorner,
                    range = 0f..SlimRecentsController.MAX_CORNER_DP.toFloat(), unit = " dp",
                    offLabel = stringResource(R.string.recents_slim_corner_square),
                    onChange = { quiltCorner = it },
                    onCommit = { prefs.edit().putInt(SlimRecentsController.KEY_QUILT_CORNER_DP, quiltCorner.toInt()).apply() }
                )
            }
            AppearanceSlider(
                label = stringResource(R.string.recents_slim_anim_duration), value = animPct, range = 0f..200f,
                offLabel = stringResource(R.string.recents_slim_anim_off),
                onChange = { animPct = it },
                onCommit = { prefs.edit().putInt(SlimRecentsController.KEY_ANIM_DURATION, animPct.toInt()).apply() }
            )
            Text(
                stringResource(R.string.recents_slim_anim_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!blurSupported) {
                Text(
                    stringResource(R.string.recents_slim_blur_unsupported),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AppearanceSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    enabled: Boolean = true, offLabel: String? = null, unit: String = "%", onChange: (Float) -> Unit, onCommit: () -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(if (value.toInt() == 0 && offLabel != null) offLabel else "${value.toInt()}$unit", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onChange, onValueChangeFinished = onCommit, valueRange = range, enabled = enabled)
    }
}
