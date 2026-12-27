package com.kgr.q25toolbox.modules.hotfix

import android.content.Context
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell

/**
 * Adds an overlay with a usable power profile. LineageOS ships placeholders for the Q25 (0.1 mA for the screen), and
 * Android's Settings hides the per-app battery list when the screen is under 10 mA. The values are estimates taken from
 * other phones with the same processor: see overlay/power_profile, which also builds the bundled overlay.
 *
 * It is a new file next to the ROM's overlays, so nothing of the ROM is replaced. Root only: the shell user may neither
 * create overlays nor install one that targets the framework.
 */
object PowerProfileFix {

    const val TARGET = "/product/overlay/Q25PowerProfile.apk"
    private const val ASSET = "hotfixes/power_profile/power_profile.overlay"
    private const val SOURCE = "${HotfixController.HOTFIXES_DIR}/Q25PowerProfile.apk"

    /** The limit Settings uses (MIN_AVERAGE_POWER_THRESHOLD_MILLI_AMP). */
    private const val MIN_SCREEN_MA = 10.0
    private val SCREEN_FULL = Regex("""^\s*screen\.full\.display0=([0-9.eE+-]+)""", RegexOption.MULTILINE)

    fun romProfileIsPlaceholder(): Boolean =
        isPlaceholder(RootShell.run("dumpsys batterystats --power-profile 2>/dev/null").outString)

    /** False when the value cannot be read: then there is no evidence that the profile needs replacing. */
    internal fun isPlaceholder(dump: String): Boolean =
        SCREEN_FULL.find(dump)?.groupValues?.get(1)?.toDoubleOrNull()?.let { it < MIN_SCREEN_MA } ?: false

    fun buildFiles(context: Context): List<FixFile>? {
        RootShell.run("mkdir -p '${HotfixController.HOTFIXES_DIR}'")
        if (!AssetInstaller.installAsset(context, ASSET, SOURCE, "644").success) return null
        return listOf(FixFile(TARGET, SOURCE, "u:object_r:system_file:s0"))
    }
}
