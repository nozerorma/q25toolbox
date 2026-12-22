package com.kgr.q25toolbox.modules

import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.modules.HookHandshake.HookHealth
import com.kgr.q25toolbox.xposed.GestureHookInit

/**
 * App side of [GestureHookInit]: tells the launcher hook to skip the native bottom swipe-up while the custom
 * bottom strip is on, and reads back whether the hook has really run in the launcher.
 */
object NativeBottomGesture {

    /** Writes the Settings.Global flag the hook reads from the saved setting (root; blocking: off the main thread). */
    fun sync(context: android.content.Context) {
        val v = if (GestureSettings.nativeBottomOff(context)) 1 else 0
        RootShell.run("settings put global ${GestureHookInit.PREF_OFF} $v")
    }

    /** Where the hook leaves its proof of life: inside the launcher's own `files/` dir. Pure, for tests. */
    internal fun statePath(pkg: String) = "/data/user/0/$pkg/files/${GestureHookInit.STATE_FILE}"

    /** Whether the proof file comes from the launcher process running now ([pids] as `pidof` prints them). Pure, for tests. */
    internal fun writtenByPid(state: String, pids: String): Boolean {
        val pid = Regex("""pid=(\d+)""").find(state)?.groupValues?.get(1) ?: return false
        return pid in pids.split(' ')
    }

    private const val VECTOR_CLI = "/data/adb/lspd/cli"
    private const val SELF = "com.kgr.q25toolbox"

    /**
     * Whether LSPosed (Vector) will load the hook: the module enabled and a launcher in its scope. Null when it cannot
     * be asked (no Vector command line tool). Blocking (root).
     */
    fun enabledInVector(): Boolean? {
        val out = RootShell.run("[ -x $VECTOR_CLI ] && { $VECTOR_CLI modules ls; echo '#'; $VECTOR_CLI scope ls $SELF; }").outString
        if ('#' !in out) return null
        return parseVectorState(out.substringBefore('#'), out.substringAfter('#'))
    }

    internal fun parseVectorState(modules: String, scope: String): Boolean =
        modules.lines().any { l -> l.trim().split(Regex("\\s+")).let { it.first() == SELF && it.last() == "enabled" } } &&
            scope.lines().any { it.trim().split(Regex("\\s+")).first() in RecentsTweaksController.HOOK_PACKAGES }

    /**
     * Enables the module for the installed launcher and restarts it until the hook is in. Vector applies a change a
     * moment after its command returns, and a launcher started before that runs without the hook, hence the wait and
     * the second try. Blocking (root), up to about 15 seconds.
     */
    fun enableInVector(): Boolean {
        val pkgs = RecentsTweaksController.HOOK_PACKAGES.filter { HookHandshake.installedVersionCode(it) != null }
        if (pkgs.isEmpty()) return false
        if (enabledInVector() != true) {
            RootShell.run("$VECTOR_CLI modules enable $SELF && $VECTOR_CLI scope add $SELF ${pkgs.joinToString(" ") { "$it/0" }}")
            if (enabledInVector() != true) return false
        }
        repeat(2) {
            Thread.sleep(3000)
            RootShell.run(pkgs.joinToString("; ") { "kill ${'$'}(pidof $it) 2>/dev/null" })
            Thread.sleep(4000)
            if (hookHealth() == HookHealth.OK) return true
        }
        return false
    }

    /** OK if the hook has run in the installed launcher build; UNKNOWN if not seen yet. Blocking (root). */
    fun hookHealth(): HookHealth {
        for (pkg in RecentsTweaksController.HOOK_PACKAGES) {
            val state = RootShell.run(
                RecentsTweaksController.inGlobalNs("cat ${statePath(pkg)} 2>/dev/null")
            ).outString
            if (state.isBlank()) { android.util.Log.i("Q25Toolbox", "gestureHook[$pkg]: no state file at ${statePath(pkg)}"); continue }
            val installed = HookHandshake.installedVersionCode(pkg)
            // The file outlives the process that wrote it: with the module switched off in LSPosed it used to read OK.
            val pid = RootShell.run("pidof $pkg").outString.trim()
            val h = if (writtenByPid(state, pid)) HookHandshake.parseHandshake(state, installed) else HookHealth.UNKNOWN
            android.util.Log.i("Q25Toolbox", "gestureHook[$pkg]: state=${state.replace("\n", "|")} installed=$installed -> $h")
            return h
        }
        return HookHealth.UNKNOWN
    }
}
