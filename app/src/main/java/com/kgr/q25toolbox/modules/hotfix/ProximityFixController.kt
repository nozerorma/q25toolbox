package com.kgr.q25toolbox.modules.hotfix

import android.content.Context
import android.util.Log
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell
import java.io.File

data class ProxFixConfig(
    val nearDelta: Int = 1250,
    val farDelta: Int = 240,
    val releaseDropMin: Int = 320,
    val releaseDropPct: Int = 45
) {
    fun clamped(): ProxFixConfig {
        val near = nearDelta.coerceIn(NEAR_DELTA_RANGE)
        val far = farDelta.coerceAtMost(near - 50).coerceIn(FAR_DELTA_RANGE)
        val dropMin = releaseDropMin.coerceIn(RELEASE_DROP_MIN_RANGE)
        val dropPct = releaseDropPct.coerceIn(RELEASE_DROP_PCT_RANGE)
        return ProxFixConfig(
            nearDelta = near,
            farDelta = far,
            releaseDropMin = dropMin,
            releaseDropPct = dropPct
        )
    }

    fun isDefault(): Boolean = this == BALANCED

    fun toConfigText(): String {
        val c = clamped()
        return buildString {
            appendLine("# Q25 Proximity Sensor Fix configuration")
            appendLine("# Auto-reloaded by sensors.mt6789.so within ~500 ms")
            appendLine("near_delta=${c.nearDelta}")
            appendLine("far_delta=${c.farDelta}")
            appendLine("near_debounce=2")
            appendLine("far_debounce=2")
            appendLine("release_drop_min=${c.releaseDropMin}")
            appendLine("release_drop_pct=${c.releaseDropPct}")
            appendLine("plateau_tol=80")
            appendLine("plateau_samples=5")
            appendLine("far_up_tol=40")
            appendLine("far_up_samples=16")
        }
    }

    companion object {
        val NEAR_DELTA_RANGE = 150..1500
        val FAR_DELTA_RANGE = 50..1200
        val RELEASE_DROP_MIN_RANGE = 100..1000
        val RELEASE_DROP_PCT_RANGE = 20..80

        val SENSITIVE = ProxFixConfig(nearDelta = 380, farDelta = 180, releaseDropMin = 240, releaseDropPct = 40)
        // Recorded on a Q25: handling the phone raises the signal by up to 1006, covering the sensor by about 3900.
        val BALANCED = ProxFixConfig(nearDelta = 1250, farDelta = 240, releaseDropMin = 320, releaseDropPct = 45)
        val CONSERVATIVE = ProxFixConfig(nearDelta = 1500, farDelta = 320, releaseDropMin = 420, releaseDropPct = 50)

        fun parse(text: String): ProxFixConfig {
            var near = BALANCED.nearDelta
            var far = BALANCED.farDelta
            var dropMin = BALANCED.releaseDropMin
            var dropPct = BALANCED.releaseDropPct
            text.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim().toIntOrNull() ?: return@forEach
                when (key) {
                    "near_delta" -> near = value
                    "far_delta" -> far = value
                    "release_drop_min" -> dropMin = value
                    "release_drop_pct" -> dropPct = value
                }
            }
            return ProxFixConfig(near, far, dropMin, dropPct).clamped()
        }
    }
}

data class ProxLiveStatus(
    val active: Boolean,
    val isNear: Boolean,
    val raw: Int,
    val baseline: Int,
    val peak: Int,
    val nearThresh: Int,
    val farThresh: Int,
    val tsMs: Long
) {
    companion object {
        fun parse(text: String): ProxLiveStatus? {
            if (text.isBlank()) return null
            val map = HashMap<String, String>()
            text.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach
                val eq = line.indexOf('=')
                if (eq <= 0) return@forEach
                map[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
            val activeInt = map["active"]?.toIntOrNull() ?: return null
            val tsMs = map["ts_ms"]?.toLongOrNull() ?: 0L
            if (activeInt == 0) {
                return ProxLiveStatus(
                    active = false,
                    isNear = false,
                    raw = 0,
                    baseline = 0,
                    peak = 0,
                    nearThresh = 0,
                    farThresh = 0,
                    tsMs = tsMs
                )
            }
            val raw = map["raw"]?.toIntOrNull() ?: return null
            val baseline = map["baseline"]?.toIntOrNull() ?: return null
            val peak = map["peak"]?.toIntOrNull() ?: 0
            val nearThresh = map["near_thresh"]?.toIntOrNull() ?: 0
            val farThresh = map["far_thresh"]?.toIntOrNull() ?: 0
            val isNear = map["state"].equals("NEAR", ignoreCase = true)
            return ProxLiveStatus(
                active = true,
                isNear = isNear,
                raw = raw,
                baseline = baseline,
                peak = peak,
                nearThresh = nearThresh,
                farThresh = farThresh,
                tsMs = tsMs
            )
        }
    }
}

data class ProxFixState(
    val supported: Boolean = false,
    val liveLoaded: Boolean = false,
    val standaloneModuleInstalled: Boolean = false
)

/**
 * Controller for the Zinwa Q25 (MT6789 / HX32062SE) adaptive raw-ADC proximity proxy HAL,
 * live threshold configuration, and real-time ADC telemetry.
 */
object ProximityFixController {

    private const val TAG = "ProximityFixCtrl"
    private const val PREFS = "q25_hotfixes"

    private const val KEY_NEAR_DELTA = "prox_fix_near_delta"
    private const val KEY_FAR_DELTA = "prox_fix_far_delta"
    private const val KEY_DROP_MIN = "prox_fix_drop_min"
    private const val KEY_DROP_PCT = "prox_fix_drop_pct"

    const val ASSET_PROXY_SO = "hotfixes/proximity_fix/sensors.mt6789.so"
    const val PROX_DIR = "/data/adb/q25_hotfixes/proximity_fix"
    const val PROX_PROXY_PATH = "$PROX_DIR/sensors.mt6789.so"

    const val VENDOR_HW_DIR = "/vendor/lib64/hw"
    const val VENDOR_HAL_PATH = "$VENDOR_HW_DIR/sensors.mt6789.so"
    const val VENDOR_REAL_PATH = "$VENDOR_HW_DIR/sensors.mt6789.real.so"

    const val KSU_MODULE_DIR = "/data/adb/modules/q25_prox_fix"
    const val SENSOR_CONF_DIR = "/data/vendor/sensor"
    const val CONF_PATH = "$SENSOR_CONF_DIR/q25_prox.conf"
    const val LIVE_STATUS_PATH = "$SENSOR_CONF_DIR/q25_prox_live"

    /** What versions up to 4.8 redirected or mounted themselves. */
    internal val LEGACY_TARGETS = listOf(VENDOR_HAL_PATH, VENDOR_REAL_PATH, VENDOR_HW_DIR)
    private const val STOCK_MIN_BYTES = 100_000L

    private fun getPrefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun inspect(): ProxFixState {
        val cmd = """
            SUPPORTED=0
            [ -f '$VENDOR_HAL_PATH' ] && SUPPORTED=1
            LIVE=0
            PID=${'$'}(pidof android.hardware.sensors-service.multihal 2>/dev/null)
            if [ -n "${'$'}PID" ] && grep -q 'sensors.mt6789.real.so' "/proc/${'$'}PID/maps" 2>/dev/null; then
                LIVE=1
            fi
            KSU=0
            if [ -f '$KSU_MODULE_DIR/system/vendor/lib64/hw/sensors.mt6789.so' ] && [ ! -f '$KSU_MODULE_DIR/disable' ] && [ ! -f '$KSU_MODULE_DIR/remove' ]; then
                KSU=1
            fi
            echo "${'$'}SUPPORTED|${'$'}LIVE|${'$'}KSU"
        """.trimIndent()
        val parts = RootShell.run(cmd).outString.trim().split("|")
        val supported = parts.getOrNull(0) == "1"
        val liveLoaded = parts.getOrNull(1) == "1"
        val standaloneModule = parts.getOrNull(2) == "1"
        return ProxFixState(
            supported = supported,
            liveLoaded = liveLoaded,
            standaloneModuleInstalled = standaloneModule
        )
    }

    fun getSavedConfig(context: Context): ProxFixConfig {
        val p = getPrefs(context)
        return ProxFixConfig(
            nearDelta = p.getInt(KEY_NEAR_DELTA, ProxFixConfig.BALANCED.nearDelta),
            farDelta = p.getInt(KEY_FAR_DELTA, ProxFixConfig.BALANCED.farDelta),
            releaseDropMin = p.getInt(KEY_DROP_MIN, ProxFixConfig.BALANCED.releaseDropMin),
            releaseDropPct = p.getInt(KEY_DROP_PCT, ProxFixConfig.BALANCED.releaseDropPct)
        ).clamped()
    }

    fun readConfig(context: Context): ProxFixConfig {
        val text = RootShell.run("cat '$CONF_PATH' 2>/dev/null").outString
        if (text.isBlank()) return getSavedConfig(context)
        return ProxFixConfig.parse(text)
    }

    fun saveConfig(context: Context, cfg: ProxFixConfig): Boolean {
        val c = cfg.clamped()
        getPrefs(context).edit()
            .putInt(KEY_NEAR_DELTA, c.nearDelta)
            .putInt(KEY_FAR_DELTA, c.farDelta)
            .putInt(KEY_DROP_MIN, c.releaseDropMin)
            .putInt(KEY_DROP_PCT, c.releaseDropPct)
            .apply()

        val tmp = File(context.cacheDir, "q25_prox.conf.tmp")
        return try {
            tmp.writeText(c.toConfigText())
            val cmd = """
                mkdir -p '$SENSOR_CONF_DIR' && \
                chown system:system '$SENSOR_CONF_DIR' 2>/dev/null || true && \
                cp '${tmp.absolutePath}' '$CONF_PATH.tmp' && \
                chown system:system '$CONF_PATH.tmp' && \
                chmod 0644 '$CONF_PATH.tmp' && \
                chcon u:object_r:sensor_data_file:s0 '$CONF_PATH.tmp' 2>/dev/null || true && \
                mv -f '$CONF_PATH.tmp' '$CONF_PATH'
            """.trimIndent()
            RootShell.run(cmd).success
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write $CONF_PATH", e)
            false
        } finally {
            tmp.delete()
        }
    }

    fun readLiveStatus(): ProxLiveStatus? {
        val text = RootShell.run("cat '$LIVE_STATUS_PATH' 2>/dev/null").outString
        return ProxLiveStatus.parse(text)
    }

    /**
     * The proxy takes the place of the stock HAL and loads the stock one, which moves aside as `*.real.so`.
     * Null if there is no usable stock HAL (the proxy itself is far smaller than [STOCK_MIN_BYTES]).
     */
    fun buildFiles(context: Context): List<FixFile>? {
        val stock = HotfixController.stockCopy(VENDOR_HAL_PATH) ?: return null
        val size = RootShell.run("wc -c < '$stock'").outString.trim().toLongOrNull() ?: 0
        if (size <= STOCK_MIN_BYTES) return null
        RootShell.run("mkdir -p '$PROX_DIR'")
        if (!AssetInstaller.installAsset(context, ASSET_PROXY_SO, PROX_PROXY_PATH, "644").success) return null
        // The HAL reads its thresholds from here from the first start on.
        if (!AssetInstaller.fileExists(CONF_PATH)) saveConfig(context, getSavedConfig(context))
        return listOf(FixFile(VENDOR_HAL_PATH, PROX_PROXY_PATH), FixFile(VENDOR_REAL_PATH, stock))
    }
}
