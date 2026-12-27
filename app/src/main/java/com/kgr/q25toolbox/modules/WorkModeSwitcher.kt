package com.kgr.q25toolbox.modules

import android.content.Context
import com.kgr.q25toolbox.core.Privileged
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.SystemSettings
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.service.Q25AccessibilityService

/**
 * Changes the [WorkMode]. Leaving root puts the app's boot scripts aside instead of deleting them, so that coming back
 * finds every module as it was. Everything here is blocking.
 */
object WorkModeSwitcher {

    private const val SERVICE_D = "/data/adb/service.d"
    internal const val PAUSED = "/data/adb/q25toolbox/paused"
    private const val DISABLED_LIST = "$PAUSED/modules"

    /** Background scripts, started again on return. */
    private val DAEMONS = listOf("block_telemetry.sh", "pin_keys.sh")

    /** Scripts that only do something during boot. */
    private val BOOT_ONLY = listOf("adb_wireless.sh")

    /** The part of the system fixes that is not a mounted file: 50 MP sensor driver, KeyMint patch, dex2oat hiding. */
    private const val FIXES_BOOT = "q25_hotfixes_boot.sh"

    /** Root modules installed by this app that replace system files. */
    private val FIX_MODULES = listOf("q25_toolbox_fixes", "q25_adblock")

    /**
     * To ROOTLESS. While root is still there, the scripts are stopped and put aside; with [disableFixes] the system fixes
     * and AdBlock are switched off too, from the next reboot on. Otherwise they stay complete: the root manager keeps
     * applying them by itself, although this app no longer manages them. Without root there is nothing to clean up.
     */
    fun toRootless(context: Context, disableFixes: Boolean) {
        if (WorkMode.current == WorkMode.ROOT && RootShell.isRootAvailable()) {
            // First: it takes the old mounted key layout down, which needs root.
            KeyRemapController.applySettings(prefs(context))
            migrateScripts(context)
            SystemSettings.ensureGranted()
            val names = (DAEMONS + BOOT_ONLY + if (disableFixes) listOf(FIXES_BOOT) else emptyList()).joinToString(" ")
            RootShell.run(
                "mkdir -p $PAUSED; for s in $names; do [ -f $SERVICE_D/\$s ] || continue; mv -f $SERVICE_D/\$s $PAUSED/\$s; " +
                    "for p in \$(pgrep -f $SERVICE_D/\$s); do for c in \$(pgrep -P \$p); do kill \$c 2>/dev/null; done; kill \$p 2>/dev/null; done; done; true"
            )
            if (disableFixes) RootShell.run(
                "for m in ${FIX_MODULES.joinToString(" ")}; do d=/data/adb/modules/\$m; " +
                    "[ -d \$d ] && [ ! -f \$d/disable ] && touch \$d/disable && echo \$m >> $DISABLED_LIST; done; true"
            )
        }
        WorkMode.set(context, WorkMode.ROOTLESS)
        Privileged.closeRoot(context)
        reapply(context)
    }

    /** To ROOT; false (and no change) when root is not granted. */
    fun toRoot(context: Context): Boolean {
        if (!RootShell.canGetRoot()) return false
        WorkMode.set(context, WorkMode.ROOT)
        RootShell.run(
            "if [ -f $DISABLED_LIST ]; then while read -r m; do rm -f /data/adb/modules/\$m/disable; done < $DISABLED_LIST; rm -f $DISABLED_LIST; fi; " +
                "for s in ${(DAEMONS + BOOT_ONLY + FIXES_BOOT).joinToString(" ")}; do [ -f $PAUSED/\$s ] && mv -f $PAUSED/\$s $SERVICE_D/\$s; done; " +
                "for s in ${DAEMONS.joinToString(" ")}; do [ -f $SERVICE_D/\$s ] && ! pgrep -f $SERVICE_D/\$s >/dev/null && (nohup setsid sh $SERVICE_D/\$s </dev/null >/dev/null 2>&1 &); done; true"
        )
        DaemonMaintenance.sweep(context)
        reapply(context)
        return true
    }

    /** What used to be boot scripts and is done by the app now, in both modes. Cheap once done. */
    fun migrateScripts(context: Context) {
        DailySchedule.all.forEach { it.migrate(context) }
        IdleOff.all.forEach { it.migrate(context) }
        GmsSensorGuardController.migrate(context)
    }

    /**
     * Brings the system in line with what the user chose, for everything that needs the shell at some point. Runs when
     * a shell appears (mode changed, Shizuku started). Cheap when nothing changed.
     */
    fun reapply(context: Context) {
        if (SystemSettings.ensureGranted()) DailySchedule.all.forEach { it.refresh(context) }
        IdleOff.all.forEach { it.ensure(context) }
        GmsSensorGuardController.reapply(context)
        if (ImeCompat.isEnabled(context)) ImeCompat.apply(context)
        if (AirplaneScheduler.load(context).isNotEmpty()) AirplaneScheduler.refresh(context)
        KeyRemapController.reconcile(prefs(context))
        NativeBottomGesture.sync(context)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(Q25AccessibilityService.PREFS, Context.MODE_PRIVATE)
}
