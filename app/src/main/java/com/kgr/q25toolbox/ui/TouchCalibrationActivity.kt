package com.kgr.q25toolbox.ui

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.modules.hotfix.AffineCalibration
import com.kgr.q25toolbox.modules.hotfix.CalibrationSample
import com.kgr.q25toolbox.modules.hotfix.TouchCalibrationChoice
import com.kgr.q25toolbox.modules.hotfix.TouchCalibrationController
import com.kgr.q25toolbox.modules.hotfix.TouchCalibrationDecision
import com.kgr.q25toolbox.service.GestureStripsController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class CalibrationPhase {
    PREPARING,
    CAPTURING,
    VERIFYING,
    ERROR
}

/**
 * Target positions on a 720 px panel. The spacing is uneven on purpose: the Q25 panel has a vertical error that
 * repeats about every 104 px, and an even grid could always land on the same part of it.
 */
private val TARGETS = listOf(
    20 to 20, 262 to 34, 455 to 20, 700 to 41,
    20 to 214, 233 to 268, 498 to 239, 700 to 292,
    33 to 452, 286 to 425, 441 to 507, 687 to 478,
    20 to 700, 219 to 672, 484 to 700, 700 to 655
)
private const val PANEL_PX = 720f
private const val PASSES = 3

// A tap is asked for again if it slides, lasts too long or is clearly meant for something else.
private const val MAX_SLIDE_PX = 40f
private const val MAX_TAP_MS = 1500L
private const val MAX_MISS_PX = 100f

class TouchCalibrationActivity : ComponentActivity() {

    private companion object {
        /** Every change of the live matrix goes through this lock, so a late one cannot undo the restore. */
        val matrixLock = Any()
    }

    private var closed = false
    private var previousMatrix: AffineCalibration? = null
    private var targetDescriptor: String? = null
    private var rawSpanX = 2493f
    private var rawSpanY = 2493f

    /** Runs [block] unless the wizard has already closed. */
    private fun whileOpen(block: () -> Boolean): Boolean =
        synchronized(matrixLock) { if (closed) false else block() }

    /** Reads the calibration in use and clears it, so that the taps are measured in raw coordinates. */
    private fun startRaw(): Boolean = whileOpen {
        val info = TouchCalibrationController.inspect() ?: return@whileOpen false
        if (previousMatrix == null) previousMatrix = info.liveAffine
        targetDescriptor = info.device.descriptor
        rawSpanX = info.device.rawSpanX
        rawSpanY = info.device.rawSpanY
        TouchCalibrationController.resetToIdentity(info.device.descriptor)
    }

    /** Puts back the calibration found on entry, once, unless the result was saved. */
    private fun restorePrevious() = synchronized(matrixLock) {
        if (!closed) {
            closed = true
            previousMatrix?.let { TouchCalibrationController.applyMatrix(it, targetDescriptor) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        GestureStripsController.setSuspended(true)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                TouchCalibrationScreen()
            }
        }
    }

    /** Leaving half-way (Home, a call, screen off) must not leave the panel uncalibrated. */
    override fun onStop() {
        super.onStop()
        Thread { restorePrevious() }.start()
        if (!isFinishing) finish()
    }

    override fun onDestroy() {
        GestureStripsController.setSuspended(false)
        super.onDestroy()
    }

    @Composable
    private fun TouchCalibrationScreen() {
        val scope = rememberCoroutineScope()

        var phase by remember { mutableStateOf(CalibrationPhase.PREPARING) }
        var step by remember { mutableIntStateOf(0) }
        var order by remember { mutableStateOf(emptyList<Pair<Int, Int>>()) }
        var repeatTap by remember { mutableStateOf(false) }
        var canvasW by remember { mutableFloatStateOf(0f) }
        var canvasH by remember { mutableFloatStateOf(0f) }
        var decision by remember { mutableStateOf<TouchCalibrationDecision?>(null) }
        var livePointer by remember { mutableStateOf<Offset?>(null) }
        val samples = remember { mutableStateListOf<CalibrationSample>() }

        fun restoreAndFinish() {
            if (phase == CalibrationPhase.PREPARING) return
            phase = CalibrationPhase.PREPARING
            scope.launch {
                withContext(Dispatchers.IO) { restorePrevious() }
                setResult(RESULT_CANCELED)
                finish()
            }
        }

        fun resetToRawAndStart() {
            phase = CalibrationPhase.PREPARING
            samples.clear()
            step = 0
            repeatTap = false
            decision = null
            livePointer = null
            // Shuffled within each pass, so that tiring or shifting the grip does not look like a panel error.
            order = List(PASSES) { TARGETS.shuffled() }.flatten()
            scope.launch {
                val ok = withContext(Dispatchers.IO) { startRaw() }
                phase = if (ok) CalibrationPhase.CAPTURING else CalibrationPhase.ERROR
            }
        }

        fun evaluate() {
            val taps = samples.toList()
            phase = CalibrationPhase.PREPARING
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    TouchCalibrationController.decide(
                        taps, previousMatrix ?: AffineCalibration.IDENTITY, canvasW, canvasH, rawSpanX, rawSpanY
                    )?.takeIf { d ->
                        whileOpen { TouchCalibrationController.applyMatrix(d.matrix, targetDescriptor) }
                    }
                }
                decision = result
                phase = if (result != null) CalibrationPhase.VERIFYING else CalibrationPhase.ERROR
            }
        }

        BackHandler { restoreAndFinish() }

        LaunchedEffect(Unit) { resetToRawAndStart() }

        val target = order.getOrNull(step)
            ?.takeIf { phase == CalibrationPhase.CAPTURING && canvasW > 0f && canvasH > 0f }
            ?.let { Offset(it.first * canvasW / PANEL_PX, it.second * canvasH / PANEL_PX) }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onSizeChanged {
                    canvasW = it.width.toFloat()
                    canvasH = it.height.toFloat()
                }
                .pointerInput(phase, step, target) {
                    if (target != null) {
                        awaitEachGesture {
                            val down = awaitFirstDown()   // ignores presses taken by the Cancel button
                            val path = mutableListOf(down.position)
                            var lastTime = down.uptimeMillis
                            var singleFinger = true
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.size > 1) singleFinger = false
                                event.changes.firstOrNull { it.id == down.id }?.let {
                                    path.add(it.position)
                                    lastTime = it.uptimeMillis
                                    it.consume()
                                }
                            } while (event.changes.any { it.pressed })

                            val x = TouchCalibrationController.median(path.map { it.x })
                            val y = TouchCalibrationController.median(path.map { it.y })
                            val clean = singleFinger &&
                                lastTime - down.uptimeMillis <= MAX_TAP_MS &&
                                path.all { (it - down.position).getDistance() <= MAX_SLIDE_PX } &&
                                (Offset(x, y) - target).getDistance() <= MAX_MISS_PX
                            repeatTap = !clean
                            if (clean) {
                                samples.add(CalibrationSample(target.x, target.y, x, y))
                                if (step < order.lastIndex) step += 1 else evaluate()
                            }
                        }
                    } else if (phase == CalibrationPhase.VERIFYING) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val p = ev.changes.firstOrNull { it.pressed }
                                livePointer = p?.position
                            }
                        }
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                // Subtle 60px grid
                var gx = 60f
                while (gx < w) {
                    drawLine(Color(0xFF222222), Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
                    gx += 60f
                }
                var gy = 60f
                while (gy < h) {
                    drawLine(Color(0xFF222222), Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
                    gy += 60f
                }
                // 1px green screen border
                drawRect(
                    color = Color(0xFF00E676),
                    topLeft = Offset(0.5f, 0.5f),
                    size = androidx.compose.ui.geometry.Size(w - 1f, h - 1f),
                    style = Stroke(width = 1.5f)
                )

                target?.let { pt ->
                    drawCircle(Color(0xFFFF3D3D), radius = 20f, center = pt, style = Stroke(width = 2.5f))
                    drawLine(Color.White, Offset(pt.x - 26f, pt.y), Offset(pt.x + 26f, pt.y), strokeWidth = 1.5f)
                    drawLine(Color.White, Offset(pt.x, pt.y - 26f), Offset(pt.x, pt.y + 26f), strokeWidth = 1.5f)
                    drawCircle(Color.Yellow, radius = 3.5f, center = pt)
                }

                livePointer?.let { lp ->
                    drawCircle(Color(0xFF00E676), radius = 16f, center = lp, style = Stroke(width = 2f))
                    drawLine(Color(0xFF00E676), Offset(lp.x - 32f, lp.y), Offset(lp.x + 32f, lp.y), strokeWidth = 2f)
                    drawLine(Color(0xFF00E676), Offset(lp.x, lp.y - 32f), Offset(lp.x, lp.y + 32f), strokeWidth = 2f)
                }
            }

            when (phase) {
                CalibrationPhase.PREPARING -> {
                    Surface(
                        modifier = Modifier.align(Alignment.Center),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xDD1A1A1A)
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp))
                            Text(
                                text = stringResource(R.string.touch_cal_wizard_preparing),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White
                            )
                        }
                    }
                }

                CalibrationPhase.CAPTURING -> {
                    // Always in the half without the target
                    val bannerAlign =
                        if ((target?.y ?: 0f) < canvasH / 2f) Alignment.BottomCenter else Alignment.TopCenter
                    Surface(
                        modifier = Modifier
                            .align(bannerAlign)
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xCC161616)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.touch_cal_wizard_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = if (repeatTap) stringResource(R.string.touch_cal_wizard_repeat)
                                    else stringResource(R.string.touch_cal_wizard_hint, step + 1, order.size),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCCCCCC)
                                )
                            }
                            TextButton(onClick = { restoreAndFinish() }) {
                                Text(stringResource(android.R.string.cancel))
                            }
                        }
                    }
                }

                CalibrationPhase.VERIFYING -> {
                    val result = decision
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 36.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xE0181818)
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.touch_cal_wizard_verify_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            if (result != null) {
                                Text(
                                    text = stringResource(
                                        when (result.choice) {
                                            TouchCalibrationChoice.NEW -> R.string.touch_cal_result_new
                                            TouchCalibrationChoice.PRESET -> R.string.touch_cal_result_preset
                                            TouchCalibrationChoice.CURRENT -> R.string.touch_cal_result_current
                                            TouchCalibrationChoice.NONE -> R.string.touch_cal_result_none
                                        }
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFF81C784)
                                )
                                Text(
                                    text = stringResource(
                                        R.string.touch_cal_result_errors,
                                        result.newPx, result.presetPx, result.currentPx, result.nonePx
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFCCCCCC)
                                )
                            }
                            Text(
                                text = stringResource(R.string.touch_cal_wizard_verify_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCCCCCC)
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                            ) {
                                TextButton(onClick = { restoreAndFinish() }) {
                                    Text(stringResource(android.R.string.cancel))
                                }
                                OutlinedButton(onClick = { resetToRawAndStart() }) {
                                    Text(stringResource(R.string.touch_cal_wizard_retry))
                                }
                                Button(
                                    onClick = {
                                        val res = decision ?: return@Button
                                        phase = CalibrationPhase.PREPARING
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                whileOpen {
                                                    TouchCalibrationController.saveDecision(
                                                        this@TouchCalibrationActivity, res, targetDescriptor
                                                    ).also { if (it) closed = true }
                                                }
                                            }
                                            if (ok) {
                                                setResult(RESULT_OK)
                                                finish()
                                            } else {
                                                phase = CalibrationPhase.ERROR
                                            }
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.touch_cal_wizard_save))
                                }
                            }
                        }
                    }
                }

                CalibrationPhase.ERROR -> {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xE6221818)
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.touch_cal_wizard_title),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = stringResource(R.string.touch_cal_wizard_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFFFCDD2)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                            ) {
                                TextButton(onClick = { restoreAndFinish() }) {
                                    Text(stringResource(android.R.string.cancel))
                                }
                                Button(onClick = { resetToRawAndStart() }) {
                                    Text(stringResource(R.string.touch_cal_wizard_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
