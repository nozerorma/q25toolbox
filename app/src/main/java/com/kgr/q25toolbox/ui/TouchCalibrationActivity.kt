package com.kgr.q25toolbox.ui

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kgr.q25toolbox.R
import com.kgr.q25toolbox.modules.hotfix.AffineCalibration
import com.kgr.q25toolbox.modules.hotfix.CalibrationFitResult
import com.kgr.q25toolbox.modules.hotfix.CalibrationSample
import com.kgr.q25toolbox.modules.hotfix.TouchCalibrationController
import com.kgr.q25toolbox.service.GestureStripsController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.hypot

private enum class CalibrationPhase {
    PREPARING,
    CAPTURING,
    VERIFYING,
    ERROR
}

class TouchCalibrationActivity : ComponentActivity() {

    private var saved = false
    private var previousMatrix: AffineCalibration = AffineCalibration.IDENTITY
    private var targetDescriptor: String? = null
    private var rawSpanX = 2493f
    private var rawSpanY = 2493f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

    override fun onDestroy() {
        GestureStripsController.setSuspended(false)
        super.onDestroy()
    }

    @Composable
    private fun TouchCalibrationScreen() {
        val scope = rememberCoroutineScope()
        val textMeasurer = rememberTextMeasurer()

        var phase by remember { mutableStateOf(CalibrationPhase.PREPARING) }
        var step by remember { mutableIntStateOf(0) }
        var canvasW by remember { mutableFloatStateOf(0f) }
        var canvasH by remember { mutableFloatStateOf(0f) }
        var lastAcceptedAt by remember { mutableStateOf(0L) }
        var fitResult by remember { mutableStateOf<CalibrationFitResult?>(null) }
        var livePointer by remember { mutableStateOf<Offset?>(null) }
        val samples = remember { mutableStateListOf<CalibrationSample>() }

        fun restoreAndFinish() {
            if (phase == CalibrationPhase.PREPARING) return
            phase = CalibrationPhase.PREPARING
            scope.launch {
                withContext(Dispatchers.IO) {
                    if (!saved && targetDescriptor != null) {
                        TouchCalibrationController.applyMatrix(previousMatrix, targetDescriptor)
                    }
                }
                GestureStripsController.setSuspended(false)
                setResult(if (saved) RESULT_OK else RESULT_CANCELED)
                finish()
            }
        }

        fun resetToRawAndStart() {
            phase = CalibrationPhase.PREPARING
            samples.clear()
            step = 0
            fitResult = null
            livePointer = null
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    TouchCalibrationController.resetToIdentity(targetDescriptor)
                }
                lastAcceptedAt = SystemClock.uptimeMillis()
                phase = if (ok) CalibrationPhase.CAPTURING else CalibrationPhase.ERROR
            }
        }

        BackHandler { restoreAndFinish() }

        LaunchedEffect(Unit) {
            val ready = withContext(Dispatchers.IO) {
                val info = TouchCalibrationController.inspect() ?: return@withContext false
                previousMatrix = info.liveAffine
                targetDescriptor = info.device.descriptor
                rawSpanX = info.device.rawSpanX
                rawSpanY = info.device.rawSpanY
                TouchCalibrationController.resetToIdentity(info.device.descriptor)
            }
            lastAcceptedAt = SystemClock.uptimeMillis()
            phase = if (ready) CalibrationPhase.CAPTURING else CalibrationPhase.ERROR
        }

        DisposableEffect(Unit) {
            onDispose { GestureStripsController.setSuspended(false) }
        }

        val targets = remember(canvasW, canvasH) {
            if (canvasW <= 120f || canvasH <= 120f) emptyList()
            else {
                val m = 40f
                listOf(
                    Offset(m, m),
                    Offset(canvasW / 2f, m),
                    Offset(canvasW - m, m),
                    Offset(m, canvasH / 2f),
                    Offset(canvasW / 2f, canvasH / 2f),
                    Offset(canvasW - m, canvasH / 2f),
                    Offset(m, canvasH - m),
                    Offset(canvasW / 2f, canvasH - m),
                    Offset(canvasW - m, canvasH - m)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onSizeChanged {
                    canvasW = it.width.toFloat()
                    canvasH = it.height.toFloat()
                }
                .pointerInput(phase, step, targets) {
                    if (phase == CalibrationPhase.CAPTURING && targets.size == 9) {
                        awaitPointerEventScope {
                            while (true) {
                                val firstDown = awaitPointerEvent()
                                val downChange = firstDown.changes.firstOrNull { it.pressed } ?: continue
                                val downPos = downChange.position
                                var lastPos = downPos
                                downChange.consume()

                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val active = ev.changes.firstOrNull { it.id == downChange.id } ?: ev.changes.firstOrNull()
                                    if (active != null && active.pressed) {
                                        lastPos = active.position
                                        active.consume()
                                    }
                                    if (ev.changes.none { it.pressed }) {
                                        active?.let { lastPos = it.position; it.consume() }
                                        break
                                    }
                                }

                                val now = SystemClock.uptimeMillis()
                                if (now - lastAcceptedAt < 250L) continue
                                val dragDist = hypot(
                                    (lastPos.x - downPos.x).toDouble(),
                                    (lastPos.y - downPos.y).toDouble()
                                ).toFloat()
                                if (dragDist > 120f) continue

                                val currentTarget = targets.getOrNull(step) ?: continue
                                lastAcceptedAt = now
                                samples.add(
                                    CalibrationSample(
                                        targetX = currentTarget.x,
                                        targetY = currentTarget.y,
                                        measuredX = lastPos.x,
                                        measuredY = lastPos.y
                                    )
                                )
                                if (step < 8) {
                                    step += 1
                                } else {
                                    val captured = samples.toList()
                                    phase = CalibrationPhase.PREPARING
                                    scope.launch {
                                        val fit = TouchCalibrationController.solveAffine(
                                            samples = captured,
                                            screenW = canvasW,
                                            screenH = canvasH,
                                            rawSpanX = rawSpanX,
                                            rawSpanY = rawSpanY
                                        )
                                        val applied = if (fit != null) {
                                            withContext(Dispatchers.IO) {
                                                TouchCalibrationController.applyMatrix(fit.matrix, targetDescriptor)
                                            }
                                        } else {
                                            false
                                        }
                                        if (fit != null && applied) {
                                            fitResult = fit
                                            phase = CalibrationPhase.VERIFYING
                                        } else {
                                            phase = CalibrationPhase.ERROR
                                        }
                                    }
                                    break
                                }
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
                    drawLine(
                        color = if (kotlin.math.abs(gx - w / 2f) < 30f) Color(0xFF3C3C3C) else Color(0xFF222222),
                        start = Offset(gx, 0f),
                        end = Offset(gx, h),
                        strokeWidth = 1f
                    )
                    gx += 60f
                }
                var gy = 60f
                while (gy < h) {
                    drawLine(
                        color = if (kotlin.math.abs(gy - h / 2f) < 30f) Color(0xFF3C3C3C) else Color(0xFF222222),
                        start = Offset(0f, gy),
                        end = Offset(w, gy),
                        strokeWidth = 1f
                    )
                    gy += 60f
                }
                // 1px green screen border
                drawRect(
                    color = Color(0xFF00E676),
                    topLeft = Offset(0.5f, 0.5f),
                    size = androidx.compose.ui.geometry.Size(w - 1f, h - 1f),
                    style = Stroke(width = 1.5f)
                )

                if (targets.size == 9) {
                    targets.forEachIndexed { idx, pt ->
                        val isActive = phase == CalibrationPhase.CAPTURING && idx == step
                        val isDone = phase == CalibrationPhase.VERIFYING || (phase == CalibrationPhase.CAPTURING && idx < step)
                        when {
                            isActive -> {
                                drawCircle(
                                    color = Color(0xFFFF3D3D),
                                    radius = 20f,
                                    center = pt,
                                    style = Stroke(width = 2.5f)
                                )
                                drawLine(Color.White, Offset(pt.x - 26f, pt.y), Offset(pt.x + 26f, pt.y), strokeWidth = 1.5f)
                                drawLine(Color.White, Offset(pt.x, pt.y - 26f), Offset(pt.x, pt.y + 26f), strokeWidth = 1.5f)
                                drawCircle(Color.Yellow, radius = 3.5f, center = pt)
                                drawTargetNumber(textMeasurer, idx + 1, pt, w, h, Color.White)
                            }
                            isDone -> {
                                drawCircle(
                                    color = Color(0xFF2E7D32),
                                    radius = 12f,
                                    center = pt,
                                    style = Stroke(width = 1.5f)
                                )
                                drawCircle(Color(0xFF66BB6A), radius = 3f, center = pt)
                            }
                            else -> {
                                drawCircle(
                                    color = Color(0xFF424242),
                                    radius = 10f,
                                    center = pt,
                                    style = Stroke(width = 1.2f)
                                )
                            }
                        }
                    }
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
                    val bannerAlign = if (step < 3) Alignment.BottomCenter else Alignment.TopCenter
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
                                    text = "${stringResource(R.string.touch_cal_wizard_title)} (${step + 1}/9)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Text(
                                    text = stringResource(R.string.touch_cal_wizard_hint, step + 1, 9),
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
                    val fit = fitResult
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
                            if (fit != null) {
                                Text(
                                    text = stringResource(
                                        R.string.touch_cal_wizard_verify_stats,
                                        fit.rmsBeforePx,
                                        fit.rmsAfterPx
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF81C784)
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
                                        val res = fitResult ?: return@Button
                                        phase = CalibrationPhase.PREPARING
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                TouchCalibrationController.saveAndApplyCustom(
                                                    this@TouchCalibrationActivity,
                                                    res,
                                                    targetDescriptor
                                                )
                                            }
                                            if (ok) {
                                                saved = true
                                                GestureStripsController.setSuspended(false)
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

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawTargetNumber(
    textMeasurer: TextMeasurer,
    num: Int,
    pt: Offset,
    w: Float,
    h: Float,
    color: Color
) {
    val ox = if (pt.x > w * 0.7f) -46f else 24f
    val oy = if (pt.y > h * 0.7f) -54f else 20f
    val measured = textMeasurer.measure(
        text = num.toString(),
        style = TextStyle(color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    )
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(pt.x + ox, pt.y + oy)
    )
}
