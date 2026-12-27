package com.kgr.q25toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.ShizukuShell
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.modules.WorkModeSwitcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun workModeLabel(mode: WorkMode): String =
    stringResource(if (mode == WorkMode.ROOT) R.string.work_mode_root else R.string.work_mode_rootless)

/** Marks what only works in root mode, in both modes; without root it also says where to change that. */
@Composable
fun NeedsRootLabel(mode: WorkMode = WorkMode.current) = Text(
    stringResource(if (mode == WorkMode.ROOT) R.string.needs_root else R.string.needs_root_mode),
    style = MaterialTheme.typography.labelMedium,
    color = if (mode == WorkMode.ROOT) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
)

/** The look of something that cannot be used now, also told to screen readers. */
fun Modifier.greyedOut(on: Boolean): Modifier = if (on) alpha(0.5f).semantics { disabled() } else this

/** Chooses how the app gets privileges. [onDone] gets the mode in force when the dialog closes. */
@Composable
fun WorkModeDialog(onDone: (WorkMode) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var choice by remember { mutableStateOf(WorkMode.current) }
    var shizuku by remember { mutableStateOf(ShizukuShell.State.NOT_INSTALLED) }
    var disableFixes by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var rootDenied by remember { mutableStateOf(false) }

    // The user leaves to start Shizuku or answers its prompt: keep the state current while the dialog is open.
    LaunchedEffect(Unit) {
        while (true) {
            shizuku = withContext(Dispatchers.IO) { ShizukuShell.state(context) }
            delay(1000)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDone(WorkMode.current) },
        title = { Text(stringResource(R.string.work_mode_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (mode in listOf(WorkMode.ROOTLESS, WorkMode.ROOT)) {
                    Row(
                        Modifier.fillMaxWidth().selectable(choice == mode, enabled = !busy, role = Role.RadioButton) { choice = mode; rootDenied = false },
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RadioButton(selected = choice == mode, onClick = null)
                        Column {
                            Text(workModeLabel(mode), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(if (mode == WorkMode.ROOT) R.string.work_mode_root_desc else R.string.work_mode_rootless_desc),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                if (choice == WorkMode.ROOTLESS) {
                    ShizukuState(shizuku)
                    if (WorkMode.current == WorkMode.ROOT) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = disableFixes, onCheckedChange = { disableFixes = it }, enabled = !busy)
                            Text(stringResource(R.string.work_mode_disable_fixes), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                if (rootDenied) {
                    Text(stringResource(R.string.work_mode_root_denied), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                // Without a working Shizuku the rootless mode could do nothing, so it cannot be switched to yet.
                enabled = !busy && (choice == WorkMode.ROOT || shizuku == ShizukuShell.State.READY),
                onClick = {
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            if (choice == WorkMode.ROOT) WorkModeSwitcher.toRoot(context)
                            else { WorkModeSwitcher.toRootless(context, disableFixes); true }
                        }
                        busy = false
                        if (ok) onDone(WorkMode.current) else rootDenied = true
                    }
                }
            ) { Text(stringResource(R.string.work_mode_apply)) }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = { onDone(WorkMode.current) }) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}

/** First start on a phone without root: ask, instead of leaving every module silently failing. */
@Composable
fun WorkModeFirstRun(onChanged: (WorkMode) -> Unit) {
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        show = withContext(Dispatchers.IO) {
            if (WorkMode.isChosen(context)) false
            else if (RootShell.canGetRoot()) { WorkMode.set(context, WorkMode.ROOT); false }
            else true
        }
    }
    if (show) WorkModeDialog { show = false; onChanged(it) }
}

/** What Shizuku is missing, if anything, and the button that leads there. */
@Composable
private fun ShizukuState(state: ShizukuShell.State) {
    val context = LocalContext.current
    Text(
        stringResource(
            when (state) {
                ShizukuShell.State.NOT_INSTALLED -> R.string.shizuku_not_installed
                ShizukuShell.State.NOT_RUNNING -> R.string.shizuku_not_running
                ShizukuShell.State.NO_PERMISSION -> R.string.shizuku_no_permission
                ShizukuShell.State.READY -> R.string.shizuku_ready
            }
        ),
        style = MaterialTheme.typography.bodySmall,
        color = if (state == ShizukuShell.State.READY) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    )
    when (state) {
        ShizukuShell.State.NO_PERMISSION ->
            OutlinedButton(onClick = { ShizukuShell.requestPermission() }) { Text(stringResource(R.string.shizuku_allow)) }
        ShizukuShell.State.READY -> {}
        else -> OutlinedButton(onClick = { ShizukuShell.openManager(context) }) { Text(stringResource(R.string.shizuku_open)) }
    }
}

/** Followed while the screen is visible; null until first known. [onReady] runs when Shizuku becomes ready. */
@Composable
private fun rememberShizukuState(onReady: () -> Unit = {}): ShizukuShell.State? {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var state by remember { mutableStateOf<ShizukuShell.State?>(null) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = withContext(Dispatchers.IO) { ShizukuShell.state(context) }
                if (now == ShizukuShell.State.READY && state != null && state != now) onReady()
                state = now
                delay(1500)
            }
        }
    }
    return state
}

/** For the home screen: the mode in force and, without root, whether Shizuku is there. [onClick] leads to the setting. */
@Composable
fun WorkModeCard(mode: WorkMode, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.work_mode_title), style = MaterialTheme.typography.titleMedium)
            Text(workModeLabel(mode), style = MaterialTheme.typography.bodyMedium)
            if (mode == WorkMode.ROOTLESS) rememberShizukuState()?.let { ShizukuState(it) }
        }
    }
}

/** On top of a module that needs the shell, while Shizuku is not ready. [onReady] runs when it becomes so. */
@Composable
fun ShizukuNotice(onReady: () -> Unit) {
    val state = rememberShizukuState(onReady)
    if (state == null || state == ShizukuShell.State.READY) return
    Card(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ShizukuState(state)
            Text(stringResource(R.string.shizuku_needed_here), style = MaterialTheme.typography.bodySmall)
        }
    }
}
