package com.kgr.q25toolbox.modules

import android.content.Context
import android.provider.Settings
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.SystemCalls
import com.kgr.q25toolbox.core.WorkMode

/**
 * Switches off the system's own bottom swipe-up.
 *
 * The swipe belongs to gesture navigation, so three-button navigation removes it. On a phone without a navigation bar,
 * like the Q25, nothing else changes: no bar appears and no screen is lost. That takes one command, needs no root and
 * Android remembers it. Where the system does show a bar the buttons would appear, so there it is not offered.
 */
object NativeBottomGesture {

    enum class Status { ON, OFF, FAILED, UNSUPPORTED }

    private const val OVERLAY = "com.android.internal.systemui.navbar"
    private const val MODE_BUTTONS = 0
    private const val MODE_GESTURAL = 2
    /** Set while the three-button navigation is ours, so that a user who chose it keeps it. */
    private const val KEY_FORCED = "nav_buttons_forced"
    /** Setting of the LSPosed hook that did this up to version 4.8.1. */
    private const val OLD_HOOK_KEY = "q25_native_bottom_gesture_off"

    private fun prefs(c: Context) = c.getSharedPreferences("native_gesture", Context.MODE_PRIVATE)

    private fun navigationMode(c: Context) = Settings.Secure.getInt(c.contentResolver, "navigation_mode", -1)

    @Volatile private var bar: Boolean? = null

    private fun hasBar(): Boolean? = bar ?: SystemCalls.hasNavigationBar()?.also { bar = it }

    /** Brings the system in line with the saved setting. Blocking: off the main thread. */
    @Synchronized
    fun sync(context: Context) {
        cleanUpHook(context)
        if (hasBar() != false) return // there is a bar, or no privileges right now to ask
        val off = GestureSettings.nativeBottomOff(context)
        val p = prefs(context)
        val mode = navigationMode(context)
        if (off && mode == MODE_GESTURAL) {
            if (enable("threebutton")) p.edit().putBoolean(KEY_FORCED, true).apply()
        } else if (!off && p.getBoolean(KEY_FORCED, false)) {
            if (mode != MODE_BUTTONS || enable("gestural")) p.edit().remove(KEY_FORCED).apply()
        }
    }

    /** Removes what the old hook used: its setting, and with root the file it left in the launcher's data. */
    private fun cleanUpHook(c: Context) {
        if (Settings.Global.getString(c.contentResolver, OLD_HOOK_KEY) == null) return
        if (WorkMode.current == WorkMode.ROOT) RootShell.run(RecentsTweaksController.inGlobalNs(
            "rm -f /data/user/0/com.android.launcher3/files/q25toolbox_gesture_hook.state /data/user/0/org.lineageos.trebuchet/files/q25toolbox_gesture_hook.state"
        ))
        RootShell.run("settings delete global $OLD_HOOK_KEY")
    }

    private fun enable(mode: String) = RootShell.run("cmd overlay enable-exclusive --category $OVERLAY.$mode").success

    /** What is really in force, for the settings screen. Blocking. */
    fun status(context: Context): Status = when {
        hasBar() == true -> Status.UNSUPPORTED
        !GestureSettings.nativeBottomOff(context) -> Status.ON
        navigationMode(context) == MODE_BUTTONS || (hasBar() == false && navigationMode(context) != MODE_GESTURAL) -> Status.OFF
        else -> Status.FAILED
    }
}
