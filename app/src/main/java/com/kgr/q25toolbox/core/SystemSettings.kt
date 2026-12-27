package com.kgr.q25toolbox.core

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

/**
 * Android's settings tables, written by the app itself. That takes two permissions no dialog offers in full, but the
 * shell can grant them once and they last until the app is uninstalled ([ensureGranted]). From then on neither root nor
 * Shizuku is involved, so it also works right after a reboot. Without them the shell is asked to do the write.
 */
object SystemSettings {

    enum class Table(val shellName: String) { SYSTEM("system"), SECURE("secure"), GLOBAL("global") }

    private lateinit var app: Context
    private val resolver: ContentResolver get() = app.contentResolver

    internal fun init(context: Context) { app = context.applicationContext }

    fun canWriteSecure(): Boolean = holds(Manifest.permission.WRITE_SECURE_SETTINGS)

    /** Gets the permissions if some way to the shell is open right now. Blocking. True when they are in place. */
    fun ensureGranted(): Boolean {
        val missing = buildList {
            if (!canWriteSecure()) add("pm grant ${app.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")
            if (!Settings.System.canWrite(app)) add("appops set ${app.packageName} WRITE_SETTINGS allow")
        }
        if (missing.isNotEmpty()) RootShell.run(missing.joinToString("; "))
        return canWriteSecure()
    }

    fun holds(permission: String): Boolean = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Gets more permissions of the manifest through the shell. Blocking. True when they are in place. */
    fun grant(vararg permissions: String): Boolean {
        val missing = permissions.filterNot(::holds)
        if (missing.isNotEmpty()) RootShell.run(missing.joinToString("; ") { "pm grant ${app.packageName} $it" })
        return permissions.all(::holds)
    }

    /** Null when the setting is not set. Some hidden settings may not be read by apps: those go through the shell. */
    fun get(table: Table, key: String): String? = try {
        when (table) {
            Table.SYSTEM -> Settings.System.getString(resolver, key)
            Table.SECURE -> Settings.Secure.getString(resolver, key)
            Table.GLOBAL -> Settings.Global.getString(resolver, key)
        }
    } catch (_: SecurityException) {
        RootShell.run("settings get ${table.shellName} $key").outString.trim().takeIf { it.isNotEmpty() && it != "null" }
    }

    fun getInt(table: Table, key: String): Int? = get(table, key)?.toIntOrNull()

    fun put(table: Table, key: String, value: Any): Boolean {
        try {
            val v = value.toString()
            val ok = when (table) {
                Table.SYSTEM -> Settings.System.putString(resolver, key, v)
                Table.SECURE -> Settings.Secure.putString(resolver, key, v)
                Table.GLOBAL -> Settings.Global.putString(resolver, key, v)
            }
            if (ok) return true
        } catch (e: RuntimeException) { // SecurityException, or IllegalArgumentException for a hidden system setting
            Log.d("Q25Toolbox", "SystemSettings: $key through the shell (${e.message})")
        }
        return RootShell.run("settings put ${table.shellName} $key $value").success
    }
}
