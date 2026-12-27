package com.kgr.q25toolbox.core

import android.Manifest.permission.BATTERY_STATS
import android.Manifest.permission.DUMP
import android.Manifest.permission.PACKAGE_USAGE_STATS
import android.util.Log
import java.io.IOException

/**
 * `dumpsys` run by the app itself. The permissions it takes are granted once by the shell, like those of
 * [SystemSettings]; without them the shell runs it. The lists were found by trying on Android 17: with one missing, the
 * dump breaks off at the first part that needs it.
 */
enum class SystemDump(private val service: String, private vararg val permissions: String) {
    LOCATION("location", DUMP, BATTERY_STATS, "android.permission.INTERACT_ACROSS_USERS"),
    BATTERY("batterystats", DUMP, BATTERY_STATS, "android.permission.INTERACT_ACROSS_USERS", PACKAGE_USAGE_STATS);

    fun granted() = permissions.all(SystemSettings::holds)

    /** Blocking. True when they are in place. */
    fun grant() = SystemSettings.grant(*permissions)

    /** The output, from whichever way gives one that contains [expected]. Blocking. */
    fun run(expected: String, vararg args: String): String {
        if (granted()) try {
            val p = ProcessBuilder("/system/bin/dumpsys", service, *args).redirectErrorStream(true).start()
            p.outputStream.close()
            val out = p.inputStream.bufferedReader().readText()
            if (expected in out) return out
        } catch (e: IOException) {
            Log.w("Q25Toolbox", "SystemDump $service", e)
        }
        return RootShell.run("dumpsys $service ${args.joinToString(" ")}").outString
    }
}
