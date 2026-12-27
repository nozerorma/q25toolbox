package com.kgr.q25toolbox.modules

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.receiver.AirplaneSchedulerReceiver

/**
 * Switches a radio off after some minutes without use. Nothing polls: Android tells when the radio is switched on (or
 * loses its last device), one alarm waits for the timeout, and only then is its use looked at.
 */
abstract class IdleOff(
    private val id: String,
    /** The root script that did this up to version 4.8.1. */
    private val oldScript: String,
    private val requestCode: Int,
) {
    data class Config(val enabled: Boolean, val minutes: Int)

    val action = "com.kgr.q25toolbox.IDLE_CHECK_$id"

    protected fun prefs(c: Context) = c.getSharedPreferences("idle_off", Context.MODE_PRIVATE)

    fun get(c: Context) = prefs(c).let { Config(it.getBoolean("${id}_on", false), it.getInt("${id}_minutes", DEFAULT_TIMEOUT)) }

    /** Blocking. */
    fun set(c: Context, cfg: Config) {
        prefs(c).edit().putBoolean("${id}_on", cfg.enabled).putInt("${id}_minutes", cfg.minutes).apply()
        if (cfg.enabled) grant(c)
        start(c)
    }

    /** Whether the permissions this needs are in place. */
    abstract fun granted(c: Context): Boolean

    /** Asks the shell for them, if one is within reach; they last until the app is uninstalled. Blocking. */
    abstract fun grant(c: Context)

    protected abstract fun isOn(c: Context): Boolean

    /** The timeout begins now. */
    protected open fun onStart(c: Context) {}

    /** After the timeout: 0 = unused, switch it off; a number = look again in so many ms; null = an event will tell. */
    protected abstract fun waitMore(c: Context, timeoutMs: Long): Long?

    protected abstract fun switchOff(c: Context): Boolean

    /** Begins the timeout, or drops it when there is nothing to wait for. Blocking. */
    @Synchronized
    fun start(c: Context) {
        cancel(c)
        val cfg = get(c)
        if (!cfg.enabled || !isOn(c)) return
        onStart(c)
        arm(c, cfg.minutes * 60_000L)
    }

    /** Brings a lost alarm back (reboot, app update, app stopped) without restarting a timeout that is running. Blocking. */
    @Synchronized
    fun ensure(c: Context) {
        val cfg = get(c)
        if (!cfg.enabled) return
        if (!granted(c)) grant(c)
        val left = prefs(c).getLong(deadlineKey, 0) - SystemClock.elapsedRealtime()
        if (left in 1..cfg.minutes * 60_000L && isOn(c)) arm(c, left) else start(c)
    }

    /** The alarm. Blocking. */
    @Synchronized
    fun check(c: Context) {
        cancel(c)
        val cfg = get(c)
        if (!cfg.enabled || !isOn(c)) return
        val more = waitMore(c, cfg.minutes * 60_000L)
        when {
            more == null -> Log.i(TAG, "idleOff $id: in use")
            more > 0 -> { Log.i(TAG, "idleOff $id: used lately, next look in ${more / 1000} s"); arm(c, more) }
            else -> Log.i(TAG, "idleOff $id: switched off = ${switchOff(c)}")
        }
    }

    fun cancel(c: Context) {
        c.getSystemService(AlarmManager::class.java).cancel(pending(c))
        prefs(c).edit().remove(deadlineKey).apply()
    }

    private val deadlineKey = "${id}_deadline"

    private fun arm(c: Context, delayMs: Long) {
        val at = SystemClock.elapsedRealtime() + delayMs
        val alarms = c.getSystemService(AlarmManager::class.java)
        // It has to wake the phone: an idle radio at night is what this is for.
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(c))
        else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(c))
        prefs(c).edit().putLong(deadlineKey, at).apply()
    }

    private fun pending(c: Context) = PendingIntent.getBroadcast(
        c, requestCode, Intent(c, AirplaneSchedulerReceiver::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    /**
     * Takes over the timeout of the old root script, wherever it is (in place, or put aside by the rootless mode), and
     * removes the script. A choice already made in the app wins. Blocking.
     */
    fun migrate(c: Context) {
        if (WorkMode.current != WorkMode.ROOT || prefs(c).getBoolean("${id}_migrated", false) || !RootShell.isRootAvailable()) return
        for (dir in listOf("/data/adb/service.d", WorkModeSwitcher.PAUSED)) {
            val minutes = timeout(AssetInstaller.readFile("$dir/$oldScript")) ?: continue
            if (!prefs(c).contains("${id}_on")) set(c, Config(true, minutes))
            val state = "/data/adb/.${oldScript.removeSuffix(".sh")}"
            RootShell.run("kill \$(pgrep -f $oldScript) 2>/dev/null; rm -f '$dir/$oldScript' $state.lock $state.log")
        }
        prefs(c).edit().putBoolean("${id}_migrated", true).apply()
    }

    companion object {
        private const val TAG = "Q25Toolbox"
        const val DEFAULT_TIMEOUT = 15
        val TIMEOUT_OPTIONS = listOf(5, 10, 15, 30, 60)
        val all: List<IdleOff> get() = listOf(BtIdleController, LocationIdleController)

        internal fun timeout(script: String): Int? =
            Regex("""(?m)^\s*TIMEOUT=(\d+)""").find(script)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }
}
