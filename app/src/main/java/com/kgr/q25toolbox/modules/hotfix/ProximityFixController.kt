package com.kgr.q25toolbox.modules.hotfix

import android.content.Context
import android.util.Log
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell
import java.io.File

data class ProxFixConfig(
    val nearDelta: Int = 500,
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
        val BALANCED = ProxFixConfig(nearDelta = 500, farDelta = 240, releaseDropMin = 320, releaseDropPct = 45)
        val CONSERVATIVE = ProxFixConfig(nearDelta = 700, farDelta = 320, releaseDropMin = 420, releaseDropPct = 50)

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
    val standaloneModuleInstalled: Boolean = false,
    val toolboxApplied: Boolean = false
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
    const val PROX_REAL_PATH = "$PROX_DIR/sensors.mt6789.real.so"

    const val VENDOR_HW_DIR = "/vendor/lib64/hw"
    const val VENDOR_HAL_PATH = "$VENDOR_HW_DIR/sensors.mt6789.so"
    const val VENDOR_REAL_PATH = "$VENDOR_HW_DIR/sensors.mt6789.real.so"

    const val KSU_MODULE_DIR = "/data/adb/modules/q25_prox_fix"
    const val SENSOR_CONF_DIR = "/data/vendor/sensor"
    const val CONF_PATH = "$SENSOR_CONF_DIR/q25_prox.conf"
    const val LIVE_STATUS_PATH = "$SENSOR_CONF_DIR/q25_prox_live"

    private const val TMPFS_DIR = "/dev/q25_prox_hw"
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
            BIND=0
            if grep -q ' $VENDOR_HW_DIR ' /proc/mounts 2>/dev/null; then
                BIND=1
            fi
            echo "${'$'}SUPPORTED|${'$'}LIVE|${'$'}KSU|${'$'}BIND"
        """.trimIndent()
        val parts = RootShell.run(cmd).outString.trim().split("|")
        val supported = parts.getOrNull(0) == "1"
        val liveLoaded = parts.getOrNull(1) == "1"
        val standaloneModule = parts.getOrNull(2) == "1"
        val bindMounted = parts.getOrNull(3) == "1"
        val vfsRedirected = VfsManager.isRedirectActive(VENDOR_HAL_PATH)
        return ProxFixState(
            supported = supported,
            liveLoaded = liveLoaded,
            standaloneModuleInstalled = standaloneModule,
            toolboxApplied = bindMounted || vfsRedirected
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

    fun applyFix(context: Context): Boolean {
        if (!AssetInstaller.fileExists(VENDOR_HAL_PATH)) return false

        // Ensure real stock HAL (>100 KB) is safely backed up first
        val backupCmd = """
            mkdir -p '$PROX_DIR'
            REAL_OK=0
            if [ -f '$PROX_REAL_PATH' ]; then
                SZ=${'$'}(wc -c < '$PROX_REAL_PATH' 2>/dev/null || echo 0)
                [ "${'$'}SZ" -gt $STOCK_MIN_BYTES ] && REAL_OK=1
            fi
            if [ "${'$'}REAL_OK" = "0" ]; then
                SRC=""
                for CAND in \
                    '$VENDOR_REAL_PATH' \
                    '$KSU_MODULE_DIR/system/vendor/lib64/hw/sensors.mt6789.real.so' \
                    '$VENDOR_HAL_PATH'; do
                    if [ -f "${'$'}CAND" ]; then
                        SZ=${'$'}(wc -c < "${'$'}CAND" 2>/dev/null || echo 0)
                        if [ "${'$'}SZ" -gt $STOCK_MIN_BYTES ]; then
                            SRC="${'$'}CAND"
                            break
                        fi
                    fi
                done
                [ -n "${'$'}SRC" ] || exit 1
                cp "${'$'}SRC" '$PROX_REAL_PATH' || exit 1
            fi
            chmod 0644 '$PROX_REAL_PATH'
            chcon u:object_r:vendor_file:s0 '$PROX_REAL_PATH' 2>/dev/null || true
        """.trimIndent()
        if (!RootShell.run(backupCmd).success) {
            Log.e(TAG, "Failed to stage stock Sensor HAL backup")
            return false
        }

        // Install proxy .so from assets
        val installProxy = AssetInstaller.installAsset(context, ASSET_PROXY_SO, PROX_PROXY_PATH, "644")
        if (!installProxy.success) {
            Log.e(TAG, "Failed to install proxy asset")
            return false
        }
        RootShell.run("chcon u:object_r:vendor_file:s0 '$PROX_PROXY_PATH' 2>/dev/null || true")

        // Ensure config file exists on disk so the HAL picks up saved tuning immediately
        if (!AssetInstaller.fileExists(CONF_PATH)) {
            saveConfig(context, getSavedConfig(context))
        }

        // Apply via Hybrid Mount VFS or tmpfs bind-mount fallback, then restart HAL
        val applyCmd = """
            ${buildMountSnippet()}
            ${buildRestartHalSnippet()}
        """.trimIndent()
        if (!RootShell.run(applyCmd).success) {
            Log.e(TAG, "Failed to mount proxy HAL")
            return false
        }

        for (i in 0 until 15) {
            if (inspect().liveLoaded) return true
            Thread.sleep(200)
        }
        return inspect().liveLoaded
    }

    fun revertFix(): Boolean {
        val hm = "/data/adb/modules/hybrid_mount/hybrid-mount"
        val revertCmd = """
            if [ -x '$hm' ]; then
                '$hm' vfs rule del '$VENDOR_HAL_PATH' >/dev/null 2>&1 || true
                '$hm' vfs rule del '$VENDOR_REAL_PATH' >/dev/null 2>&1 || true
            fi
            while grep -q ' $VENDOR_HW_DIR ' /proc/mounts 2>/dev/null; do
                umount -l '$VENDOR_HW_DIR' 2>/dev/null || break
            done
            umount -l '$TMPFS_DIR' 2>/dev/null || true
            rmdir '$TMPFS_DIR' 2>/dev/null || rm -rf '$TMPFS_DIR' 2>/dev/null || true
            rm -f '$LIVE_STATUS_PATH' '$LIVE_STATUS_PATH.tmp'
            ${buildRestartHalSnippet()}
        """.trimIndent()
        RootShell.run(revertCmd)

        for (i in 0 until 15) {
            val s = inspect()
            if (!s.liveLoaded || s.standaloneModuleInstalled) return true
            Thread.sleep(200)
        }
        val finalState = inspect()
        return !finalState.liveLoaded || finalState.standaloneModuleInstalled
    }

    private fun buildMountSnippet(): String {
        val hm = "/data/adb/modules/hybrid_mount/hybrid-mount"
        return """
            if [ -x '$hm' ]; then
                '$hm' vfs rule del '$VENDOR_HAL_PATH' >/dev/null 2>&1 || true
                '$hm' vfs rule del '$VENDOR_REAL_PATH' >/dev/null 2>&1 || true
            fi
            while grep -q ' $VENDOR_HW_DIR ' /proc/mounts 2>/dev/null; do
                umount -l '$VENDOR_HW_DIR' 2>/dev/null || break
            done
            umount -l /dev/test_hw 2>/dev/null || true
            umount -l '$TMPFS_DIR' 2>/dev/null || true
            rm -rf '$TMPFS_DIR' 2>/dev/null || true

            USE_BIND=1
            if [ -x '$hm' ] && '$hm' vfs load >/dev/null 2>&1; then
                '$hm' vfs rule add '$VENDOR_REAL_PATH' '$PROX_REAL_PATH' >/dev/null 2>&1 || true
                '$hm' vfs rule add '$VENDOR_HAL_PATH' '$PROX_PROXY_PATH' >/dev/null 2>&1 || true
                if [ -f '$VENDOR_REAL_PATH' ]; then
                    SZ=${'$'}(wc -c < '$VENDOR_HAL_PATH' 2>/dev/null || echo 0)
                    [ "${'$'}SZ" -gt 0 ] && [ "${'$'}SZ" -lt $STOCK_MIN_BYTES ] && USE_BIND=0
                fi
                if [ "${'$'}USE_BIND" = "1" ]; then
                    '$hm' vfs rule del '$VENDOR_REAL_PATH' >/dev/null 2>&1 || true
                    '$hm' vfs rule del '$VENDOR_HAL_PATH' >/dev/null 2>&1 || true
                fi
            fi

            if [ "${'$'}USE_BIND" = "1" ]; then
                mkdir -p '$TMPFS_DIR' && \
                mount -t tmpfs tmpfs '$TMPFS_DIR' && \
                cp -a '$VENDOR_HW_DIR/.' '$TMPFS_DIR/' && \
                cp '$PROX_REAL_PATH' '$TMPFS_DIR/sensors.mt6789.real.so' && \
                cp '$PROX_PROXY_PATH' '$TMPFS_DIR/sensors.mt6789.so' && \
                chmod 0644 '$TMPFS_DIR/sensors.mt6789.real.so' '$TMPFS_DIR/sensors.mt6789.so' && \
                chcon -R u:object_r:vendor_file:s0 '$TMPFS_DIR' && \
                mount --bind '$TMPFS_DIR' '$VENDOR_HW_DIR'
            fi
        """.trimIndent()
    }

    private fun buildRestartHalSnippet(): String = """
        stop vendor.sensors-hal-multihal 2>/dev/null || true
        sleep 0.3
        start vendor.sensors-hal-multihal 2>/dev/null || true
    """.trimIndent()

    fun buildBootSnippet(): String {
        return """
            # Proximity Sensor Fix (HX32062SE adaptive raw-ADC proxy HAL)
            if [ -f '$PROX_PROXY_PATH' ] && [ -f '$PROX_REAL_PATH' ] && [ ! -f '$KSU_MODULE_DIR/system/vendor/lib64/hw/sensors.mt6789.so' ]; then
            ${buildMountSnippet().prependIndent("    ")}
                stop vendor.sensors-hal-multihal 2>/dev/null || true
                sleep 0.3
                start vendor.sensors-hal-multihal 2>/dev/null || true
            fi
        """.trimIndent()
    }
}
