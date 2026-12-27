package com.kgr.q25toolbox.core

import android.content.Context

/**
 * How the app gets privileges. Everything else it needs is the accessibility service, in both modes.
 *  - ROOTLESS: shell commands go through Shizuku. Modules that change system files or other apps' data are not offered.
 *  - ROOT: shell commands go through the root manager.
 */
enum class WorkMode {
    ROOTLESS, ROOT;

    companion object {
        private const val PREFS = "work_mode"
        private const val KEY = "mode"

        /** ROOT until told otherwise: that is what every version before this setting was. */
        @Volatile var current: WorkMode = ROOT
            private set

        lateinit var packageName: String private set
        lateinit var apkPath: String private set
        var versionCode = 0
            private set

        /** From the Application object, before anything can run a command. */
        fun init(context: Context) {
            packageName = context.packageName
            apkPath = context.packageCodePath
            @Suppress("DEPRECATION")
            versionCode = context.packageManager.getPackageInfo(packageName, 0).versionCode
            current = saved(context) ?: ROOT
        }

        private fun saved(context: Context): WorkMode? =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
                ?.let { n -> entries.firstOrNull { it.name == n } }

        fun isChosen(context: Context) = saved(context) != null

        fun set(context: Context, mode: WorkMode) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, mode.name).commit()
            current = mode
        }
    }
}
