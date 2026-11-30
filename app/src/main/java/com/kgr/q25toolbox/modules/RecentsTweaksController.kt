package com.kgr.q25toolbox.modules

import android.content.Context
import android.provider.Settings
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.service.Q25AccessibilityService

/**
 * Recents layout: which overlay draws the Overview, when it is ours at all.
 *
 * Two ways to draw it remain:
 *  - the launcher's own Overview (stock);
 *  - our own overlay windows, which need no hook at all: Slim List, the snapshot Masonry quilt, and the
 *    standalone two-row Grid ([com.kgr.q25toolbox.service.GridRecentsOverlayController]).
 *
 * The LSPosed Recents hook (grid and hooked masonry) was removed. Its choices now map to the standalone Grid, see
 * [LayoutMode.fromValue] and [migrateLegacyModes].
 *
 * Settings.Global key (world-readable, written with root):
 *  - `q25_recents_overlay_mode`: the [LayoutMode] value.
 */
object RecentsTweaksController {

    private const val OVERLAY_MODE_KEY = "q25_recents_overlay_mode"

    // Keys of the removed LSPosed Recents hook. Nothing writes them now; [migrateLegacyModes] deletes them.
    private const val LEGACY_LAYOUT_MODE_KEY = "bb_recents_layout_mode"
    private const val LEGACY_HOOK_OK_KEY = "q25_recents_hook_ok"
    private const val LEGACY_SCRIM_ALPHA_KEY = "q25_recents_scrim_alpha"

    /**
     * Launcher packages the native bottom-gesture hook ([com.kgr.q25toolbox.xposed.GestureHookInit]) is scoped to.
     * BenOS ships Google's launcher as com.android.launcher3; the Trebuchet name is a guard against a rename.
     */
    internal val HOOK_PACKAGES = listOf("com.android.launcher3", "org.lineageos.trebuchet")

    // Kept only for [cleanupLegacyGridPatch]: pre-v3 artifacts that an update must still be able to tear down.
    // Nothing creates them any more.
    private const val TARGET_APK = "/system_ext/priv-app/SearchLauncherQuickStep/SearchLauncherQuickStep.apk"
    private const val BOOT_SCRIPT_TARGET = "/data/adb/service.d/recents_grid_patch.sh"
    private const val LEGACY_MODULE_DIR = "/data/adb/modules/q25_recents"
    private const val LEGACY_PATCHED_APK = "/data/adb/q25toolbox/SearchLauncherQuickStep_patched.apk"

    private const val LAUNCHER_PKG = "com.android.launcher3"

    enum class LayoutMode(val value: Int) {
        STOCK(0),

        /** Standalone vertical task list drawn as our own overlay. */
        SLIM_LIST(3),

        /** Standalone snapshot quilt drawn as our own overlay. */
        QUILT(4),

        /** Standalone two-row grid (Launcher3 tablet look) drawn as our own overlay. */
        GRID_OVERLAY(5);

        /** True for the choices that are drawn by one of our own overlay windows. */
        val isOverlay: Boolean get() = this != STOCK

        companion object {
            /** Values the removed LSPosed choices were stored under (1 grid, 2 masonry, 6 grid auto) now mean the standalone Grid. */
            private val LEGACY_HOOKED_VALUES = setOf(1, 2, 6)

            fun fromValue(v: Int?): LayoutMode = when {
                v != null && v in LEGACY_HOOKED_VALUES -> GRID_OVERLAY
                else -> entries.firstOrNull { it.value == v } ?: STOCK
            }
        }
    }

    private fun globalInt(key: String): Int? =
        RootShell.run("settings get global $key").outString.trim().toIntOrNull()

    /** The user's choice (what the radio list shows). Root read. */
    fun getLayoutMode(): LayoutMode = LayoutMode.fromValue(globalInt(OVERLAY_MODE_KEY))

    /**
     * What the accessibility service should do when Recents is opened (non-root read of a world-readable key).
     * STOCK means "let the system open its Overview"; anything else is one of our overlays.
     */
    fun getOverlayMode(context: Context): LayoutMode = LayoutMode.fromValue(
        runCatching { Settings.Global.getInt(context.contentResolver, OVERLAY_MODE_KEY) }.getOrNull()
    )

    /**
     * Stores the layout choice and makes sure the physical Recents key is remapped exactly when one of our overlays
     * is what will open (see KeyRemapController). Blocking.
     */
    fun applyMode(context: Context, mode: LayoutMode) {
        RootShell.run("settings put global $OVERLAY_MODE_KEY ${mode.value}")
        val sp = context.getSharedPreferences(Q25AccessibilityService.PREFS, Context.MODE_PRIVATE)
        KeyRemapController.setRecentsOverlayRemap(sp, mode.isOverlay)
        KeyRemapController.applySettings(sp)
    }

    /**
     * One-time (and cheap when nothing is left) move off the LSPosed Recents hook. A user whose stored choice was the
     * hooked Grid or Masonry, or Grid (auto) on the hook, gets the standalone Grid, with the Recents key remapped for
     * it. Then the hook's keys are deleted: the hook also reads them, so a launcher that still runs the old hook
     * falls back to stock until it restarts. Blocking (root).
     */
    fun migrateLegacyModes(context: Context) {
        val overlay = globalInt(OVERLAY_MODE_KEY) ?: 0
        val layout = globalInt(LEGACY_LAYOUT_MODE_KEY) ?: 0
        val hookOk = globalInt(LEGACY_HOOK_OK_KEY)
        val scrim = globalInt(LEGACY_SCRIM_ALPHA_KEY)
        // 6 was Grid (auto); 0 with a hooked layout key was the v3 or hooked Grid/Masonry choice. Both are the standalone Grid now.
        val hookedChoice = overlay == 6 || (overlay == 0 && layout in setOf(1, 2))
        if (hookedChoice) applyMode(context, LayoutMode.GRID_OVERLAY)
        if (layout == 0 && hookOk == null && scrim == null && !hookedChoice) return
        RootShell.run(
            "settings delete global $LEGACY_LAYOUT_MODE_KEY ; settings delete global $LEGACY_HOOK_OK_KEY ; " +
                "settings delete global $LEGACY_SCRIM_ALPHA_KEY"
        )
    }

    // --- misc -----------------------------------------------------------------

    fun restartSystemUi(): Boolean = killProcess("com.android.systemui")

    /**
     * One-time removal of the pre-v3 bind-mounted grid patch: the KernelSU module, the 28 MB patched apk, the boot
     * script, and the live mount. Idempotent and cheap - a no-op once nothing is left. Runs from
     * [com.kgr.q25toolbox.modules.DaemonMaintenance] on every launch so an update from 2.x cleans up even if the
     * user never opens the Recents screen. (A bind mount left by the removed v3 "Recents Provider Repair" is
     * deliberately left alone: it was fixing a launcher the user needed, and nothing here can tell whether it is still wanted.)
     */
    fun cleanupLegacyGridPatch() {
        val hasLegacy = RootShell.run(
            "if [ -e '$LEGACY_MODULE_DIR' ] || [ -e '$LEGACY_PATCHED_APK' ]; then echo yes; fi"
        ).outString.trim() == "yes"
        if (!hasLegacy) return

        RootShell.run("rm -rf '$LEGACY_MODULE_DIR'")
        RootShell.run("rm -f '$LEGACY_PATCHED_APK'")
        AssetInstaller.removeFile(BOOT_SCRIPT_TARGET)
        RootShell.run(inGlobalNs("umount -l '$TARGET_APK' 2>/dev/null ; umount '$TARGET_APK' 2>/dev/null"))
        killProcess(LAUNCHER_PKG)
    }

    // `am force-stop` is a no-op for persistent apps like com.android.systemui.
    // A hard kill -9 on the actual PID always works and lets the system respawn it.
    private fun killProcess(pkg: String): Boolean {
        val pid = RootShell.run("pidof $pkg").outString.trim()
        if (pid.isEmpty()) return false
        return RootShell.run("kill -9 $pid").success
    }

    // Every app process gets its own private mount namespace on this ROM, so every mount/umount/status check
    // must run inside PID 1's global namespace.
    internal fun inGlobalNs(cmd: String): String =
        "nsenter --mount=/proc/1/ns/mnt -- sh -c '${cmd.replace("'", "'\\''")}'"
}
