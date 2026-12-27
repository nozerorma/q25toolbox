package com.kgr.q25toolbox.modules

import android.content.Context
import android.util.Log
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.ShellResult
import com.kgr.q25toolbox.core.SystemSettings
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.service.Q25AccessibilityService

/**
 * Block Google Play services' background sensor hammering (LineageOS).
 *
 * GMS's location library (com.google.android.location.collectionlib) keeps the
 * accelerometer registered at 50 Hz - plus the ambient-light sensor - in
 * short bursts that cycle every few seconds, even when no app is asking for a
 * location right then. On a device with a sensor like the icm4n607_acc that
 * shows up in battery stats as constant drain "by Google Play services".
 *
 * Revoking GMS's ACTIVITY_RECOGNITION appop (measured, on-device: the sensor
 * bursts stop while network/GPS location requests still get served) kills
 * the scanning without breaking location. State is read back from the OS
 * (`cmd appops get --uid`), never from a local pref, so the UI always shows
 * what the device actually enforces even if it was changed via adb.
 *
 * ROM quirk this exists for: on LineageOS the package-level form
 * `cmd appops set com.google.android.gms ...` is accepted (rc=0) but never
 * applied - the mode silently stays "allow". Only the UID form works, so the
 * UID is resolved at runtime on every call: it is NOT stable across devices
 * (10091 on this Q25, 10098 on a KEY2, anything elsewhere).
 *
 * The block does not outlive a reboot (observed on-device: `cmd appops get --uid`
 * then reports "No UID for ACTIVITY_RECOGNITION" and the bursts resume), so the
 * user's choice is kept in the app and [reapply] puts it back: after each boot,
 * and in the rootless mode as soon as Shizuku is started.
 */
object GmsSensorGuardController {

    private const val TAG = "Q25Toolbox"
    private const val GMS_PACKAGE = "com.google.android.gms"
    /** The boot script that repeated the block up to version 4.8.1. */
    private const val OLD_SCRIPT = "gms_guard_boot.sh"
    private const val KEY_WANTED = "gms_guard"

    private fun prefs(c: Context) = c.getSharedPreferences(Q25AccessibilityService.PREFS, Context.MODE_PRIVATE)

    /**
     * GMS's runtime UID, resolved live via `pm list packages -U`. The exact-name
     * regex is required: -U prefix-matches, so it also returns sibling packages
     * (com.google.android.gms.supervision et al.) with their own UIDs. Null when
     * GMS is missing or the parse fails - callers must treat that as "can't do
     * anything" rather than falling back to a baked-in UID.
     */
    fun gmsUid(): String? {
        val out = RootShell.run("pm list packages -U $GMS_PACKAGE").outString
        val uid = Regex("""package:$GMS_PACKAGE uid:(\d+)""").find(out)?.groupValues?.get(1)
        Log.i(TAG, "gmsUid: raw=[${out.trim().replace("\n", " | ")}] parsed=$uid")
        return uid
    }

    /** Whether the ACTIVITY_RECOGNITION UID mode is currently "ignore". */
    fun isBlocked(uid: String?): Boolean {
        if (uid == null) return false
        return RootShell.run("cmd appops get --uid $uid ACTIVITY_RECOGNITION")
            .outString.contains("ignore")
    }

    /**
     * Applies or removes the block.
     *
     * force-stopping GMS both releases already-running activity-recognition
     * listeners (the appop mode change alone leaves the "(running)" state
     * attached until the process dies) and makes a removal take effect
     * without waiting for the next GMS restart. GMS comes back on its own
     * within seconds; nothing on this ROM breaks from the restart itself.
     */
    fun setBlocked(context: Context, blocked: Boolean): ShellResult {
        val uid = gmsUid() ?: run {
            Log.w(TAG, "setBlocked($blocked): GMS uid not resolvable")
            return ShellResult(false, emptyList())
        }
        val mode = if (blocked) "ignore" else "allow"
        val result = RootShell.run("cmd appops set --uid $uid ACTIVITY_RECOGNITION $mode")
        Log.i(TAG, "setBlocked($blocked): appops rc=${result.success} out=[${result.outString.trim()}]")
        RootShell.run("am force-stop $GMS_PACKAGE")
        if (result.success) prefs(context).edit().putBoolean(KEY_WANTED, blocked).apply()
        return result
    }

    /** Puts the block back if the user wants it and the system has lost it. Blocking; does nothing without a shell. */
    fun reapply(context: Context) {
        val p = prefs(context)
        if (p.contains(KEY_WANTED) && !p.getBoolean(KEY_WANTED, false)) return
        val uid = gmsUid() ?: return
        if (isBlocked(uid)) p.edit().putBoolean(KEY_WANTED, true).apply() // also adopts one set by an older version
        else if (p.contains(KEY_WANTED)) setBlocked(context, true)
    }

    /** Takes over the choice of versions that kept it in a boot script, and removes the script. Blocking (root). */
    fun migrate(context: Context) {
        if (WorkMode.current != WorkMode.ROOT || !RootShell.isRootAvailable()) return
        val scripts = listOf("/data/adb/service.d", WorkModeSwitcher.PAUSED).map { "$it/$OLD_SCRIPT" }.filter(AssetInstaller::fileExists)
        if (scripts.isEmpty()) return
        if (!prefs(context).contains(KEY_WANTED)) prefs(context).edit().putBoolean(KEY_WANTED, true).apply()
        RootShell.run("rm -f ${scripts.joinToString(" ")}")
    }

    /*
     * Secondary toggles - the two Settings > Location > Location services
     * scan switches, the only location-related knobs exposed via `settings`.
     * Whether each is worth disabling is device-dependent (see the screen's
     * description), so they are presented independently of the main block.
     */

    private fun globalGet(key: String): Boolean =
        SystemSettings.getInt(SystemSettings.Table.GLOBAL, key) == 1

    private fun globalPut(key: String, value: Boolean): Boolean =
        SystemSettings.put(SystemSettings.Table.GLOBAL, key, if (value) 1 else 0)

    /** Settings > Location > Wi-Fi scanning ("Cerca de xarxes Wi-Fi"). */
    fun isWifiScanAlways(): Boolean = globalGet("wifi_scan_always_enabled")
    fun setWifiScanAlways(enabled: Boolean) = globalPut("wifi_scan_always_enabled", enabled)

    /** Settings > Location > Bluetooth scanning ("Cerca de dispositius Bluetooth"). */
    fun isBleScanAlways(): Boolean = globalGet("ble_scan_always_enabled")
    fun setBleScanAlways(enabled: Boolean) = globalPut("ble_scan_always_enabled", enabled)
}
