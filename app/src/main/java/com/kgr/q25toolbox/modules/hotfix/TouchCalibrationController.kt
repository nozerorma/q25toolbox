package com.kgr.q25toolbox.modules.hotfix

import android.content.Context
import android.util.Log
import com.kgr.q25toolbox.core.RootShell
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

data class AffineCalibration(
    val xScale: Float,
    val xYMix: Float,
    val xOffset: Float,
    val yXMix: Float,
    val yScale: Float,
    val yOffset: Float
) {
    fun isIdentity(eps: Float = 1e-2f): Boolean =
        abs(xScale - 1f) < eps &&
            abs(yScale - 1f) < eps &&
            abs(xYMix) < eps &&
            abs(yXMix) < eps &&
            abs(xOffset) < 0.5f &&
            abs(yOffset) < 0.5f

    fun approxEquals(other: AffineCalibration): Boolean =
        abs(xScale - other.xScale) < 0.01f &&
            abs(xYMix - other.xYMix) < 0.01f &&
            abs(xOffset - other.xOffset) < 0.5f &&
            abs(yXMix - other.yXMix) < 0.01f &&
            abs(yScale - other.yScale) < 0.01f &&
            abs(yOffset - other.yOffset) < 0.5f

    fun applyRaw(rx: Float, ry: Float): Pair<Float, Float> =
        Pair(
            xScale * rx + xYMix * ry + xOffset,
            yXMix * rx + yScale * ry + yOffset
        )

    fun toCsv(): String = String.format(
        Locale.US,
        "%.6f,%.6f,%.4f,%.6f,%.6f,%.4f",
        xScale, xYMix, xOffset, yXMix, yScale, yOffset
    )

    companion object {
        val IDENTITY = AffineCalibration(1f, 0f, 0f, 0f, 1f, 0f)
        val Q25_PRESET = AffineCalibration(1.00898f, 0.00552f, -62.33f, -0.00250f, 0.99698f, 22.55f)

        fun fromCsv(s: String?): AffineCalibration? {
            if (s.isNullOrBlank()) return null
            val parts = s.split(",")
            if (parts.size != 6) return null
            val vals = parts.map { it.trim().toFloatOrNull() ?: return null }
            if (vals.any { !it.isFinite() }) return null
            return AffineCalibration(vals[0], vals[1], vals[2], vals[3], vals[4], vals[5])
        }
    }
}

data class TouchDeviceInfo(
    val name: String,
    val descriptor: String,
    val rawMaxX: Int,
    val rawMaxY: Int
) {
    val rawSpanX: Float get() = (rawMaxX + 1).toFloat()
    val rawSpanY: Float get() = (rawMaxY + 1).toFloat()
}

data class TouchInspection(
    val device: TouchDeviceInfo,
    val liveAffine: AffineCalibration
)

data class CalibrationSample(
    val targetX: Float,
    val targetY: Float,
    val measuredX: Float,
    val measuredY: Float
)

data class CalibrationFitResult(
    val matrix: AffineCalibration,
    val rmsBeforePx: Float,
    val rmsAfterPx: Float,
    val maxBeforePx: Float,
    val maxAfterPx: Float
)

/** What the wizard can end up applying. */
enum class TouchCalibrationChoice { NONE, PRESET, CURRENT, NEW }

/** Outcome of the wizard: the average error each option leaves on the measured targets, and the best one. */
data class TouchCalibrationDecision(
    val choice: TouchCalibrationChoice,
    val matrix: AffineCalibration,
    val nonePx: Float,
    val presetPx: Float,
    val currentPx: Float,
    /** Leave-one-target-out error: each target is predicted by a fit that did not use it. */
    val newPx: Float
)

enum class TouchCalibrationSource(val key: String) {
    PRESET("preset"),
    CUSTOM("custom");

    companion object {
        fun fromKey(k: String?): TouchCalibrationSource =
            entries.firstOrNull { it.key == k } ?: PRESET
    }
}

data class OneEuroConfig(
    val minCutoff: Int,
    val beta: Int,
    val dCutoff: Int,
    val deadzone: Int
) {
    fun clamped(): OneEuroConfig = OneEuroConfig(
        minCutoff = minCutoff.coerceIn(MIN_CUTOFF_RANGE),
        beta = beta.coerceIn(BETA_RANGE),
        dCutoff = dCutoff.coerceIn(D_CUTOFF_RANGE),
        deadzone = deadzone.coerceIn(DEADZONE_RANGE)
    )

    fun isStockDefault(): Boolean = this == STOCK

    companion object {
        val MIN_CUTOFF_RANGE = 200..5000
        val BETA_RANGE = 0..20000
        val D_CUTOFF_RANGE = 200..5000
        val DEADZONE_RANGE = 0..3000

        /** LineageOS commit 517616 / stock S2716B defaults. */
        val STOCK = OneEuroConfig(minCutoff = 1000, beta = 7000, dCutoff = 1000, deadzone = 1000)
        /** Stronger stationary smoothing & wider deadzone for zero hold jitter. */
        val SMOOTH = OneEuroConfig(minCutoff = 800, beta = 5000, dCutoff = 1000, deadzone = 1500)
        /** Faster response while keeping enough deadzone to avoid stationary jitter. */
        val RESPONSIVE = OneEuroConfig(minCutoff = 2000, beta = 12000, dCutoff = 1500, deadzone = 800)
    }
}

/**
 * Native Android TouchAffineTransformation controller for the Q25 Synaptics S2716B (`s2716b_ts`)
 * digitizer. Uses `IInputManager.setTouchCalibrationForInputDevice` via `service call input` so
 * calibration takes effect immediately without kernel patches, daemons, or reboots and persists in
 * `/data/system/input-manager-state.xml` across OTA / LineageOS nightly updates.
 */
object TouchCalibrationController {

    private const val TAG = "TouchCalibrationCtrl"
    private const val PREFS = "q25_hotfixes"
    private const val KEY_SOURCE = "touch_cal_source"
    private const val KEY_CUSTOM_MATRIX = "touch_cal_custom_matrix"
    private const val KEY_CUSTOM_RMS = "touch_cal_custom_rms"

    private const val KEY_ONE_EURO_ENABLED = "touch_one_euro_enabled"
    private const val KEY_ONE_EURO_MIN_CUTOFF = "touch_one_euro_min_cutoff"
    private const val KEY_ONE_EURO_BETA = "touch_one_euro_beta"
    private const val KEY_ONE_EURO_D_CUTOFF = "touch_one_euro_d_cutoff"
    private const val KEY_ONE_EURO_DEADZONE = "touch_one_euro_deadzone"

    const val ONE_EURO_SYSFS_DIR = "/sys/module/mtk_touchscreen_hodafonehw/parameters"

    private const val TARGET_DEVICE_NAME = "s2716b_ts"
    private const val DEFAULT_RAW_MAX = 2492
    private const val MIN_GAIN_PX = 1f
    private const val STUB_DESCRIPTOR = "Landroid/hardware/input/IInputManager\$Stub;"
    private const val TX_FIELD_NAME = "TRANSACTION_setTouchCalibrationForInputDevice"

    @Volatile
    private var cachedSetTx: Int? = null

    private fun getPrefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getSelectedSource(context: Context): TouchCalibrationSource {
        val raw = getPrefs(context).getString(KEY_SOURCE, null)
        val parsed = TouchCalibrationSource.fromKey(raw)
        return if (parsed == TouchCalibrationSource.CUSTOM && !hasCustomCalibration(context)) {
            TouchCalibrationSource.PRESET
        } else {
            parsed
        }
    }

    fun getCustomMatrix(context: Context): AffineCalibration? =
        AffineCalibration.fromCsv(getPrefs(context).getString(KEY_CUSTOM_MATRIX, null))

    fun getCustomRmsPx(context: Context): Float? {
        val prefs = getPrefs(context)
        if (!prefs.contains(KEY_CUSTOM_RMS)) return null
        val v = prefs.getFloat(KEY_CUSTOM_RMS, -1f)
        return if (v >= 0f && v.isFinite()) v else null
    }

    fun hasCustomCalibration(context: Context): Boolean = getCustomMatrix(context) != null

    fun getTargetMatrix(context: Context): AffineCalibration {
        if (getSelectedSource(context) == TouchCalibrationSource.CUSTOM) {
            getCustomMatrix(context)?.let { return it }
        }
        return AffineCalibration.Q25_PRESET
    }

    fun setSelectedSource(context: Context, source: TouchCalibrationSource): Boolean {
        if (source == TouchCalibrationSource.CUSTOM && !hasCustomCalibration(context)) return false
        getPrefs(context).edit().putString(KEY_SOURCE, source.key).apply()
        val live = inspect()?.liveAffine?.isIdentity() == false
        return if (HotfixController.isHotfixEnabled(context, HotfixId.TOUCH_CALIBRATION) || live) {
            applyMatrix(getTargetMatrix(context))
        } else {
            true
        }
    }

    /** Applies the wizard's outcome and keeps the saved profile in line with it. */
    fun saveDecision(context: Context, decision: TouchCalibrationDecision, descriptorOverride: String? = null): Boolean {
        if (!applyMatrix(decision.matrix, descriptorOverride)) return false
        when (decision.choice) {
            TouchCalibrationChoice.CURRENT -> return true
            TouchCalibrationChoice.NEW -> getPrefs(context).edit()
                .putString(KEY_CUSTOM_MATRIX, decision.matrix.toCsv())
                .putFloat(KEY_CUSTOM_RMS, decision.newPx)
                .putString(KEY_SOURCE, TouchCalibrationSource.CUSTOM.key)
                .apply()
            TouchCalibrationChoice.PRESET -> getPrefs(context).edit()
                .putString(KEY_SOURCE, TouchCalibrationSource.PRESET.key)
                .apply()
            TouchCalibrationChoice.NONE -> Unit
        }
        HotfixController.setHotfixEnabled(
            context, HotfixId.TOUCH_CALIBRATION, decision.choice != TouchCalibrationChoice.NONE
        )
        return true
    }

    fun inspect(): TouchInspection? {
        val out = RootShell.run("dumpsys input").outString
        if (out.isBlank()) return null
        return parseTouchInspectionFromDumpsys(out)
    }

    fun applyMatrix(matrix: AffineCalibration, descriptorOverride: String? = null): Boolean {
        val desc = descriptorOverride ?: inspect()?.device?.descriptor ?: return false
        if (!desc.matches(Regex("[A-Za-z0-9:_-]+"))) return false
        val tx = resolveSetCalibrationTxCode() ?: return false

        val xs = java.lang.Float.floatToRawIntBits(matrix.xScale)
        val xym = java.lang.Float.floatToRawIntBits(matrix.xYMix)
        val xo = java.lang.Float.floatToRawIntBits(matrix.xOffset)
        val yxm = java.lang.Float.floatToRawIntBits(matrix.yXMix)
        val ys = java.lang.Float.floatToRawIntBits(matrix.yScale)
        val yo = java.lang.Float.floatToRawIntBits(matrix.yOffset)

        val cmd = """
            for r in 0 1 2 3; do
                service call input $tx s16 '$desc' i32 ${'$'}r i32 1 i32 $xs i32 $xym i32 $xo i32 $yxm i32 $ys i32 $yo || exit 1
            done
        """.trimIndent()
        val res = RootShell.run(cmd)
        if (!res.success) {
            Log.w(TAG, "service call input $tx failed: ${res.outString}")
            return false
        }
        val outLower = res.outString.lowercase(Locale.US)
        if ("exception" in outLower || "error" in outLower) {
            Log.w(TAG, "service call input $tx returned error: ${res.outString}")
            return false
        }

        val live = inspect()?.liveAffine ?: return false
        return live.approxEquals(matrix)
    }

    fun resetToIdentity(descriptorOverride: String? = null): Boolean =
        applyMatrix(AffineCalibration.IDENTITY, descriptorOverride)

    // -------------------------------------------------------------------------
    // Kernel One Euro jitter filter tuning (LineageOS mtk_touchscreen_hodafonehw)
    // -------------------------------------------------------------------------

    fun isOneEuroSupported(): Boolean =
        RootShell.run("[ -w '$ONE_EURO_SYSFS_DIR/one_euro_min_cutoff' ] && echo yes || echo no")
            .outString.trim() == "yes"

    fun readLiveOneEuro(): OneEuroConfig? {
        val cmd = """
            cat '$ONE_EURO_SYSFS_DIR/one_euro_min_cutoff' \
                '$ONE_EURO_SYSFS_DIR/one_euro_beta' \
                '$ONE_EURO_SYSFS_DIR/one_euro_d_cutoff' \
                '$ONE_EURO_SYSFS_DIR/one_euro_deadzone' 2>/dev/null
        """.trimIndent()
        val lines = RootShell.run(cmd).outString.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.size != 4) return null
        val vals = lines.map { it.toIntOrNull() ?: return null }
        return OneEuroConfig(vals[0], vals[1], vals[2], vals[3])
    }

    fun applyOneEuro(cfg: OneEuroConfig): Boolean {
        val c = cfg.clamped()
        val cmd = """
            echo ${c.minCutoff} > '$ONE_EURO_SYSFS_DIR/one_euro_min_cutoff' && \
            echo ${c.beta} > '$ONE_EURO_SYSFS_DIR/one_euro_beta' && \
            echo ${c.dCutoff} > '$ONE_EURO_SYSFS_DIR/one_euro_d_cutoff' && \
            echo ${c.deadzone} > '$ONE_EURO_SYSFS_DIR/one_euro_deadzone'
        """.trimIndent()
        val res = RootShell.run(cmd)
        if (!res.success) {
            Log.w(TAG, "applyOneEuro failed: ${res.outString}")
            return false
        }
        return readLiveOneEuro() == c
    }

    fun isOneEuroCustomEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_ONE_EURO_ENABLED, false)

    fun getSavedOneEuro(context: Context): OneEuroConfig {
        val p = getPrefs(context)
        return OneEuroConfig(
            minCutoff = p.getInt(KEY_ONE_EURO_MIN_CUTOFF, OneEuroConfig.STOCK.minCutoff),
            beta = p.getInt(KEY_ONE_EURO_BETA, OneEuroConfig.STOCK.beta),
            dCutoff = p.getInt(KEY_ONE_EURO_D_CUTOFF, OneEuroConfig.STOCK.dCutoff),
            deadzone = p.getInt(KEY_ONE_EURO_DEADZONE, OneEuroConfig.STOCK.deadzone)
        ).clamped()
    }

    fun setOneEuroCustomEnabled(context: Context, enabled: Boolean): Boolean {
        if (enabled) {
            val target = getSavedOneEuro(context)
            if (!applyOneEuro(target)) return false
            getPrefs(context).edit().putBoolean(KEY_ONE_EURO_ENABLED, true).apply()
        } else {
            if (!applyOneEuro(OneEuroConfig.STOCK)) return false
            getPrefs(context).edit().putBoolean(KEY_ONE_EURO_ENABLED, false).apply()
        }
        HotfixController.reconcileBootScript(context)
        return true
    }

    fun saveAndApplyOneEuro(context: Context, cfg: OneEuroConfig): Boolean {
        val c = cfg.clamped()
        if (!applyOneEuro(c)) return false
        getPrefs(context).edit()
            .putBoolean(KEY_ONE_EURO_ENABLED, true)
            .putInt(KEY_ONE_EURO_MIN_CUTOFF, c.minCutoff)
            .putInt(KEY_ONE_EURO_BETA, c.beta)
            .putInt(KEY_ONE_EURO_D_CUTOFF, c.dCutoff)
            .putInt(KEY_ONE_EURO_DEADZONE, c.deadzone)
            .apply()
        HotfixController.reconcileBootScript(context)
        return true
    }

    fun resetOneEuroToStock(context: Context): Boolean =
        saveAndApplyOneEuro(context, OneEuroConfig.STOCK)

    fun buildOneEuroBootSnippet(cfg: OneEuroConfig): String {
        val c = cfg.clamped()
        return """
            for i in ${'$'}(seq 1 20); do [ -w '$ONE_EURO_SYSFS_DIR/one_euro_min_cutoff' ] && break; sleep 0.5; done
            if [ -w '$ONE_EURO_SYSFS_DIR/one_euro_min_cutoff' ]; then
                echo ${c.minCutoff} > '$ONE_EURO_SYSFS_DIR/one_euro_min_cutoff'
                echo ${c.beta} > '$ONE_EURO_SYSFS_DIR/one_euro_beta'
                echo ${c.dCutoff} > '$ONE_EURO_SYSFS_DIR/one_euro_d_cutoff'
                echo ${c.deadzone} > '$ONE_EURO_SYSFS_DIR/one_euro_deadzone'
            fi
        """.trimIndent()
    }

    /**
     * Fits a 2D affine transformation in raw digitizer coordinate space mapping measured
     * coordinates to target coordinates using ordinary least squares (3x3 normal equations).
     */
    fun solveAffine(
        samples: List<CalibrationSample>,
        screenW: Float,
        screenH: Float,
        rawSpanX: Float,
        rawSpanY: Float
    ): CalibrationFitResult? {
        if (samples.size < 3 || screenW <= 0f || screenH <= 0f || rawSpanX <= 0f || rawSpanY <= 0f) {
            return null
        }
        val n = samples.size
        val rows = Array(n) { i ->
            val s = samples[i]
            doubleArrayOf(
                (s.measuredX * rawSpanX / screenW).toDouble(),
                (s.measuredY * rawSpanY / screenH).toDouble(),
                1.0
            )
        }
        val bx = DoubleArray(n) { i -> (samples[i].targetX * rawSpanX / screenW).toDouble() }
        val by = DoubleArray(n) { i -> (samples[i].targetY * rawSpanY / screenH).toDouble() }

        val cx = solveNormalEquations3x3(rows, bx) ?: return null
        val cy = solveNormalEquations3x3(rows, by) ?: return null

        val matrix = AffineCalibration(
            xScale = cx[0].toFloat(),
            xYMix = cx[1].toFloat(),
            xOffset = cx[2].toFloat(),
            yXMix = cy[0].toFloat(),
            yScale = cy[1].toFloat(),
            yOffset = cy[2].toFloat()
        )
        val floats = floatArrayOf(
            matrix.xScale, matrix.xYMix, matrix.xOffset,
            matrix.yXMix, matrix.yScale, matrix.yOffset
        )
        if (floats.any { !it.isFinite() }) return null
        if (matrix.xScale !in 0.75f..1.35f || matrix.yScale !in 0.75f..1.35f) return null
        if (abs(matrix.xYMix) > 0.25f || abs(matrix.yXMix) > 0.25f) return null
        if (abs(matrix.xOffset) > rawSpanX * 0.25f || abs(matrix.yOffset) > rawSpanY * 0.25f) return null

        var sumSqBefore = 0.0
        var sumSqAfter = 0.0
        var maxBefore = 0f
        var maxAfter = 0f
        for (s in samples) {
            val eb = hypot((s.measuredX - s.targetX).toDouble(), (s.measuredY - s.targetY).toDouble()).toFloat()
            sumSqBefore += eb * eb
            if (eb > maxBefore) maxBefore = eb

            val rx = s.measuredX * rawSpanX / screenW
            val ry = s.measuredY * rawSpanY / screenH
            val (calRx, calRy) = matrix.applyRaw(rx, ry)
            val calPxX = calRx * screenW / rawSpanX
            val calPxY = calRy * screenH / rawSpanY
            val ea = hypot((calPxX - s.targetX).toDouble(), (calPxY - s.targetY).toDouble()).toFloat()
            sumSqAfter += ea * ea
            if (ea > maxAfter) maxAfter = ea
        }

        return CalibrationFitResult(
            matrix = matrix,
            rmsBeforePx = sqrt(sumSqBefore / n).toFloat(),
            rmsAfterPx = sqrt(sumSqAfter / n).toFloat(),
            maxBeforePx = maxBefore,
            maxAfterPx = maxAfter
        )
    }

    /**
     * Chooses between no calibration, the preset, the one in use and a new fit.
     *
     * Repeated taps are reduced to their median per target, which drops a stray tap. The new fit is judged on
     * targets it has not seen; the others need no fitting, so their plain error is comparable. A plain offset is
     * preferred over the full matrix, and any existing option over a new one, unless the gain reaches
     * [MIN_GAIN_PX]: on two real sessions of one Q25 smaller gains did not carry over to the other session.
     */
    fun decide(
        taps: List<CalibrationSample>,
        current: AffineCalibration,
        screenW: Float,
        screenH: Float,
        rawSpanX: Float,
        rawSpanY: Float
    ): TouchCalibrationDecision? {
        if (screenW <= 0f || screenH <= 0f || rawSpanX <= 0f || rawSpanY <= 0f) return null
        val points = taps.groupBy { it.targetX to it.targetY }.map { (target, group) ->
            CalibrationSample(
                target.first, target.second,
                median(group.map { it.measuredX }), median(group.map { it.measuredY })
            )
        }
        if (points.size < 6) return null

        fun errorSq(m: AffineCalibration, s: CalibrationSample): Double {
            val (x, y) = m.applyRaw(s.measuredX * rawSpanX / screenW, s.measuredY * rawSpanY / screenH)
            val dx = (x * screenW / rawSpanX - s.targetX).toDouble()
            val dy = (y * screenH / rawSpanY - s.targetY).toDouble()
            return dx * dx + dy * dy
        }
        fun rms(m: AffineCalibration) = sqrt(points.sumOf { errorSq(m, it) } / points.size).toFloat()

        val offsetFit = { s: List<CalibrationSample> ->
            AffineCalibration.IDENTITY.copy(
                xOffset = (s.sumOf { (it.targetX - it.measuredX).toDouble() } / s.size * rawSpanX / screenW).toFloat(),
                yOffset = (s.sumOf { (it.targetY - it.measuredY).toDouble() } / s.size * rawSpanY / screenH).toFloat()
            )
        }
        val affineFit = { s: List<CalibrationSample> -> solveAffine(s, screenW, screenH, rawSpanX, rawSpanY)?.matrix }
        fun heldOutRms(fit: (List<CalibrationSample>) -> AffineCalibration?): Float {
            var sum = 0.0
            for (p in points) sum += errorSq(fit(points - p) ?: return Float.MAX_VALUE, p)
            return sqrt(sum / points.size).toFloat()
        }

        val offsetPx = heldOutRms(offsetFit)
        val affinePx = heldOutRms(affineFit)
        val affine = affineFit(points)
        val useAffine = affine != null && affinePx < offsetPx - MIN_GAIN_PX
        val newMatrix = if (useAffine) affine!! else offsetFit(points)
        val newPx = if (useAffine) affinePx else offsetPx

        val known = listOf(
            Triple(TouchCalibrationChoice.NONE, AffineCalibration.IDENTITY, rms(AffineCalibration.IDENTITY)),
            Triple(TouchCalibrationChoice.PRESET, AffineCalibration.Q25_PRESET, rms(AffineCalibration.Q25_PRESET)),
            Triple(TouchCalibrationChoice.CURRENT, current, rms(current))
        )
        val best = known.minBy { it.third }
        val takeNew = newPx < best.third - MIN_GAIN_PX
        return TouchCalibrationDecision(
            choice = if (takeNew) TouchCalibrationChoice.NEW else best.first,
            matrix = if (takeNew) newMatrix else best.second,
            nonePx = known[0].third,
            presetPx = known[1].third,
            currentPx = known[2].third,
            newPx = newPx
        )
    }

    fun median(values: List<Float>): Float {
        val s = values.sorted()
        val mid = s.size / 2
        return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2f
    }

    private fun solveNormalEquations3x3(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val k = 3
        val aug = Array(k) { DoubleArray(k + 1) }
        for (r in a.indices) {
            val row = a[r]
            for (i in 0 until k) {
                for (j in 0 until k) {
                    aug[i][j] += row[i] * row[j]
                }
                aug[i][k] += row[i] * b[r]
            }
        }
        for (col in 0 until k) {
            var piv = col
            for (r in col + 1 until k) {
                if (abs(aug[r][col]) > abs(aug[piv][col])) piv = r
            }
            if (piv != col) {
                val tmp = aug[col]
                aug[col] = aug[piv]
                aug[piv] = tmp
            }
            if (abs(aug[col][col]) < 1e-12) return null
            for (r in col + 1 until k) {
                val factor = aug[r][col] / aug[col][col]
                for (c in col..k) {
                    aug[r][c] -= factor * aug[col][c]
                }
            }
        }
        val x = DoubleArray(k)
        for (r in k - 1 downTo 0) {
            var s = aug[r][k]
            for (c in r + 1 until k) {
                s -= aug[r][c] * x[c]
            }
            x[r] = s / aug[r][r]
        }
        return x
    }

    internal fun parseTouchInspectionFromDumpsys(dumpsys: String): TouchInspection? {
        val lines = dumpsys.lineSequence().toList()

        // 1. Parse Descriptor from Event Hub State block for s2716b_ts
        var descriptor: String? = null
        var inEventHub = false
        var inTargetHubDevice = false
        for (raw in lines) {
            val line = raw.trimEnd()
            val trimmed = line.trim()
            if (trimmed.startsWith("Event Hub State:")) {
                inEventHub = true
                inTargetHubDevice = false
                continue
            }
            if (inEventHub && trimmed.startsWith("Input Reader State:")) {
                break
            }
            if (!inEventHub) continue

            if (Regex("""^\d+:\s+.+""").matches(trimmed)) {
                inTargetHubDevice = trimmed.substringAfter(":").trim().startsWith(TARGET_DEVICE_NAME)
                continue
            }
            if (inTargetHubDevice && trimmed.startsWith("Descriptor:")) {
                descriptor = trimmed.substringAfter("Descriptor:").trim()
                if (descriptor.isNotEmpty()) break
            }
        }

        if (descriptor.isNullOrBlank()) return null

        // 2. Parse Raw Touch Axes & Affine Transformation from Input Reader State
        var inReader = false
        var inTargetReader = false
        var inRawAxes = false
        var inAffine = false
        var rawMaxX = DEFAULT_RAW_MAX
        var rawMaxY = DEFAULT_RAW_MAX
        var xScale = 1f
        var xYMix = 0f
        var xOffset = 0f
        var yXMix = 0f
        var yScale = 1f
        var yOffset = 0f

        val maxRegex = Regex("""max=(\d+)""")

        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.startsWith("Input Reader State")) {
                inReader = true
                inTargetReader = false
                continue
            }
            if (!inReader) continue
            if (trimmed.startsWith("UnwantedInteractionBlocker:") || trimmed.startsWith("Input Dispatcher State:")) {
                break
            }
            if (trimmed.startsWith("Device ") && trimmed.contains(":")) {
                val devName = trimmed.substringAfter(":").trim()
                if (inTargetReader) break
                inTargetReader = (devName == TARGET_DEVICE_NAME)
                inRawAxes = false
                inAffine = false
                continue
            }
            if (!inTargetReader) continue

            when {
                trimmed == "Raw Touch Axes:" -> {
                    inRawAxes = true
                    inAffine = false
                }
                trimmed == "Affine Transformation:" -> {
                    inAffine = true
                    inRawAxes = false
                }
                trimmed.endsWith(":") -> {
                    inRawAxes = false
                    inAffine = false
                }
                inRawAxes && trimmed.startsWith("X:") -> {
                    maxRegex.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.let { rawMaxX = it }
                }
                inRawAxes && trimmed.startsWith("Y:") -> {
                    maxRegex.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.let { rawMaxY = it }
                }
                inAffine && trimmed.startsWith("X scale:") -> {
                    trimmed.substringAfter(":").trim().toFloatOrNull()?.let { xScale = it }
                }
                inAffine && trimmed.startsWith("X ymix:") -> {
                    trimmed.substringAfter(":").trim().toFloatOrNull()?.let { xYMix = it }
                }
                inAffine && trimmed.startsWith("X offset:") -> {
                    trimmed.substringAfter(":").trim().toFloatOrNull()?.let { xOffset = it }
                }
                inAffine && trimmed.startsWith("Y xmix:") -> {
                    trimmed.substringAfter(":").trim().toFloatOrNull()?.let { yXMix = it }
                }
                inAffine && trimmed.startsWith("Y scale:") -> {
                    trimmed.substringAfter(":").trim().toFloatOrNull()?.let { yScale = it }
                }
                inAffine && trimmed.startsWith("Y offset:") -> {
                    trimmed.substringAfter(":").trim().toFloatOrNull()?.let { yOffset = it }
                }
            }
        }

        return TouchInspection(
            device = TouchDeviceInfo(
                name = TARGET_DEVICE_NAME,
                descriptor = descriptor,
                rawMaxX = rawMaxX,
                rawMaxY = rawMaxY
            ),
            liveAffine = AffineCalibration(xScale, xYMix, xOffset, yXMix, yScale, yOffset)
        )
    }

    fun resolveSetCalibrationTxCode(): Int? {
        cachedSetTx?.let { return it }

        // 1. Parse /system/framework/framework.jar DEX entries directly (works on any Android version/ROM)
        try {
            val jarFile = File("/system/framework/framework.jar")
            if (jarFile.canRead()) {
                ZipFile(jarFile).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.name.endsWith(".dex")) continue
                        val dexBytes = zip.getInputStream(entry).use { it.readBytes() }
                        val code = parseDexTransactionCode(dexBytes, STUB_DESCRIPTOR, TX_FIELD_NAME)
                        if (code != null) {
                            cachedSetTx = code
                            return code
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            Log.d(TAG, "framework.jar DEX scan failed: ${e.message}")
        }

        // 2. Reflection fallback
        try {
            val stubClass = Class.forName("android.hardware.input.IInputManager\$Stub")
            val field = stubClass.getDeclaredField(TX_FIELD_NAME)
            field.isAccessible = true
            val code = field.getInt(null)
            cachedSetTx = code
            return code
        } catch (e: Throwable) {
            Log.d(TAG, "Reflection fallback failed: ${e.message}")
        }

        // 3. boot-framework.vdex fallback if framework.jar didn't have uncompressed DEX
        try {
            val vdexFile = File("/system/framework/arm64/boot-framework.vdex")
            if (vdexFile.canRead() && vdexFile.length() in 128..(128L * 1024L * 1024L)) {
                val bytes = vdexFile.readBytes()
                var pos = 0
                while (pos + 112 <= bytes.size) {
                    val idx = indexOfDexMagic(bytes, pos)
                    if (idx < 0 || idx + 112 > bytes.size) break
                    val fileSize = ByteBuffer.wrap(bytes, idx + 32, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (fileSize in 112..(bytes.size - idx)) {
                        val slice = bytes.copyOfRange(idx, idx + fileSize)
                        val code = parseDexTransactionCode(slice, STUB_DESCRIPTOR, TX_FIELD_NAME)
                        if (code != null) {
                            cachedSetTx = code
                            return code
                        }
                    }
                    pos = idx + 4
                }
            }
        } catch (e: Throwable) {
            Log.d(TAG, "boot-framework.vdex fallback failed: ${e.message}")
        }

        return null
    }

    private fun indexOfDexMagic(buf: ByteArray, start: Int): Int {
        for (i in start..buf.size - 8) {
            if (buf[i] == 0x64.toByte() &&
                buf[i + 1] == 0x65.toByte() &&
                buf[i + 2] == 0x78.toByte() &&
                buf[i + 3] == 0x0a.toByte() &&
                buf[i + 7] == 0x00.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    internal fun parseDexTransactionCode(
        dex: ByteArray,
        stubDescriptor: String,
        fieldName: String
    ): Int? {
        if (dex.size < 112) return null
        if (dex[0] != 0x64.toByte() || dex[1] != 0x65.toByte() || dex[2] != 0x78.toByte() || dex[3] != 0x0a.toByte()) {
            return null
        }
        val bb = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
        val stringIdsSize = bb.getInt(56)
        val stringIdsOff = bb.getInt(60)
        val typeIdsSize = bb.getInt(64)
        val typeIdsOff = bb.getInt(68)
        val fieldIdsSize = bb.getInt(80)
        val fieldIdsOff = bb.getInt(84)
        val classDefsSize = bb.getInt(96)
        val classDefsOff = bb.getInt(100)

        fun readUleb128(posRef: IntArray): Int {
            var res = 0
            var shift = 0
            var p = posRef[0]
            while (p < dex.size) {
                val b = dex[p].toInt() and 0xff
                p++
                res = res or ((b and 0x7f) shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            posRef[0] = p
            return res
        }

        fun getString(idx: Int): String? {
            if (idx < 0 || idx >= stringIdsSize) return null
            val off = bb.getInt(stringIdsOff + idx * 4)
            if (off < 0 || off >= dex.size) return null
            val posRef = intArrayOf(off)
            readUleb128(posRef)
            val start = posRef[0]
            var end = start
            while (end < dex.size && dex[end] != 0.toByte()) end++
            return String(dex, start, end - start, Charsets.UTF_8)
        }

        fun getType(idx: Int): String? {
            if (idx < 0 || idx >= typeIdsSize) return null
            val sIdx = bb.getInt(typeIdsOff + idx * 4)
            return getString(sIdx)
        }

        fun getFieldName(idx: Int): String? {
            if (idx < 0 || idx >= fieldIdsSize) return null
            val nameIdx = bb.getInt(fieldIdsOff + idx * 8 + 4)
            return getString(nameIdx)
        }

        fun skipEncodedValue(posRef: IntArray): Int? {
            if (posRef[0] >= dex.size) return null
            val hdr = dex[posRef[0]++].toInt() and 0xff
            val vType = hdr and 0x1f
            val vArg = hdr ushr 5
            return when (vType) {
                0x00, 0x02, 0x03, 0x04, 0x06 -> { // signed integer primitives
                    val n = vArg + 1
                    if (posRef[0] + n > dex.size) return null
                    var v = 0L
                    for (i in 0 until n) {
                        v = v or ((dex[posRef[0] + i].toLong() and 0xffL) shl (8 * i))
                    }
                    // sign-extend
                    val shift = 64 - 8 * n
                    v = (v shl shift) shr shift
                    posRef[0] += n
                    if (vType == 0x04) v.toInt() else null
                }
                0x10, 0x11, 0x17, 0x18, 0x19, 0x1a, 0x1b -> {
                    posRef[0] += vArg + 1
                    null
                }
                0x1c -> { // VALUE_ARRAY
                    val count = readUleb128(posRef)
                    repeat(count) { skipEncodedValue(posRef) }
                    null
                }
                0x1d -> { // VALUE_ANNOTATION
                    readUleb128(posRef) // type_idx
                    val count = readUleb128(posRef)
                    repeat(count) {
                        readUleb128(posRef) // name_idx
                        skipEncodedValue(posRef)
                    }
                    null
                }
                0x1e, 0x1f -> null // NULL, BOOLEAN (stored in vArg)
                else -> null
            }
        }

        for (i in 0 until classDefsSize) {
            val base = classDefsOff + i * 32
            if (base + 32 > dex.size) break
            val classIdx = bb.getInt(base)
            if (getType(classIdx) != stubDescriptor) continue

            val classDataOff = bb.getInt(base + 24)
            val staticValuesOff = bb.getInt(base + 28)
            if (classDataOff <= 0 || staticValuesOff <= 0) return null

            val p = intArrayOf(classDataOff)
            val staticFieldsSize = readUleb128(p)
            readUleb128(p) // instanceFieldsSize
            readUleb128(p) // directMethodsSize
            readUleb128(p) // virtualMethodsSize

            var targetOrder = -1
            var fieldIdx = 0
            for (sf in 0 until staticFieldsSize) {
                fieldIdx += readUleb128(p)
                readUleb128(p) // access_flags
                if (getFieldName(fieldIdx) == fieldName) {
                    targetOrder = sf
                    break
                }
            }
            if (targetOrder < 0) return null

            val vp = intArrayOf(staticValuesOff)
            val arraySize = readUleb128(vp)
            if (targetOrder >= arraySize) return null
            for (idx in 0 until arraySize) {
                val intVal = skipEncodedValue(vp)
                if (idx == targetOrder) return intVal
            }
            return null
        }
        return null
    }
}
