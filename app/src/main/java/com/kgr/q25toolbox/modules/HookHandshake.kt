package com.kgr.q25toolbox.modules

import com.kgr.q25toolbox.core.RootShell

/**
 * Handshake shared by the LSPosed hooks that run inside another app (the launcher for the native bottom gesture, the
 * Google app for Circle to Search). After installing its hooks, the hook writes a small state file into that app's
 * files dir. The app reads it as root and compares the versionCode recorded there with the one installed now, so an
 * app update invalidates a stale "ok" until the hook has run on the new build.
 */
object HookHandshake {

    /** Outcome of the handshake for the app build that is installed right now. */
    enum class HookHealth { OK, BROKEN, UNKNOWN }

    /** versionCode of [pkg] as dumpsys reports it, or null when it is not installed. Blocking (root). */
    fun installedVersionCode(pkg: String): String? =
        RootShell.run("dumpsys package $pkg 2>/dev/null | grep -m1 -o 'versionCode=[0-9]*'")
            .outString.substringAfter("=", "").trim().ifEmpty { null }

    /**
     * Pure part of the check: OK only if the hook recorded `ok=1` for the installed versionCode. A missing file, or one
     * from another build, is UNKNOWN (the hook has not run on this build yet); a file saying a hook failed is BROKEN.
     * [versionKey] is the key the hook writes its versionCode under (`launcher=`, `gapp=`).
     */
    fun parseHandshake(
        state: String,
        installedVersion: String?,
        versionKey: String = "launcher"
    ): HookHealth {
        val ok = Regex("""ok=(\d)""").find(state)?.groupValues?.get(1) == "1"
        val recorded = Regex("""$versionKey=(\d+)""").find(state)?.groupValues?.get(1)
        if (recorded == null || installedVersion == null || recorded != installedVersion) return HookHealth.UNKNOWN
        return if (ok) HookHealth.OK else HookHealth.BROKEN
    }
}
