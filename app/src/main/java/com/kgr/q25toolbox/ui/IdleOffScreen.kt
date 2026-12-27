package com.kgr.q25toolbox.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.modules.BtIdleController
import com.kgr.q25toolbox.modules.IdleOff
import com.kgr.q25toolbox.modules.LocationIdleController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BtIdleScreen(onBack: () -> Unit) =
    IdleOffScreen(BtIdleController, Screen.BtIdle, R.string.bt_idle_status_on, R.string.bt_idle_status_off, R.string.bt_idle_desc, onBack)

@Composable
fun LocationIdleScreen(onBack: () -> Unit) =
    IdleOffScreen(LocationIdleController, Screen.LocationIdle, R.string.location_idle_status_on, R.string.location_idle_status_off, R.string.location_idle_desc, onBack)

@Composable
private fun IdleOffScreen(
    module: IdleOff, screen: Screen, @StringRes statusOn: Int, @StringRes statusOff: Int, @StringRes desc: Int, onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(module.get(context)) }
    var granted by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    fun apply(new: IdleOff.Config) {
        config = new
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) { module.set(context, new) }
            granted = module.granted(context)
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { module.migrate(context); module.ensure(context) }
        config = module.get(context)
        granted = module.granted(context)
    }

    ScreenScaffold(title = screen.title, onBack = onBack) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.bt_idle_enabled_label))
            Switch(checked = config.enabled, enabled = !busy, onCheckedChange = { apply(config.copy(enabled = it)) })
        }

        if (config.enabled && !granted) Text(
            stringResource(R.string.secure_settings_missing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )

        Text(stringResource(R.string.bt_idle_turn_off_after), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IdleOff.TIMEOUT_OPTIONS.forEach { opt ->
                FilterChip(
                    selected = config.minutes == opt,
                    enabled = !busy,
                    onClick = { apply(config.copy(minutes = opt)) },
                    label = {
                        Text(
                            if (opt >= 60) stringResource(R.string.bt_idle_hours, opt / 60)
                            else stringResource(R.string.bt_idle_minutes, opt)
                        )
                    }
                )
            }
        }

        Text(
            if (config.enabled) stringResource(statusOn, config.minutes) else stringResource(statusOff),
            style = MaterialTheme.typography.bodySmall
        )

        DescriptionDivider()
        Text(stringResource(desc), style = MaterialTheme.typography.bodySmall)
    }
}
