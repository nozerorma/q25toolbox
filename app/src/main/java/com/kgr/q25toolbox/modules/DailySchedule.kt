package com.kgr.q25toolbox.modules

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.kgr.q25toolbox.core.AssetInstaller
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.receiver.AirplaneSchedulerReceiver
import java.time.Instant
import java.time.ZoneId

/**
 * Switches something on at one time of the day and off at another, every day. Android alarms do the waiting, so nothing
 * runs in between. It acts at the two edges only: what the user changes by hand in between stays until the next one.
 */
class DailySchedule private constructor(
    private val id: String,
    /** The root script that did this up to version 4.8.1. */
    private val oldScript: String,
    private val requestCode: Int,
    private val apply: (Context, Boolean) -> Unit,
) {
    data class Window(val enabled: Boolean, val start: Int, val end: Int)

    private fun prefs(c: Context) = c.getSharedPreferences("daily_schedules", Context.MODE_PRIVATE)

    fun get(c: Context): Window = prefs(c).let {
        Window(it.getBoolean("${id}_on", false), it.getInt("${id}_start", DEFAULT_START), it.getInt("${id}_end", DEFAULT_END))
    }

    /** Saves the window and puts it into effect now. Switching the schedule off leaves the current state as it is. */
    fun set(c: Context, w: Window) {
        prefs(c).edit().putBoolean("${id}_on", w.enabled).putInt("${id}_start", w.start).putInt("${id}_end", w.end)
            .remove("${id}_last").apply()
        refresh(c)
    }

    /** Applies the state of this moment if an edge has passed since the last time, and sets the next alarm. Blocking. */
    fun refresh(c: Context): Unit = synchronized(this) {
        val w = get(c)
        val alarms = c.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(
            c, requestCode, Intent(c, AirplaneSchedulerReceiver::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (!w.enabled) { alarms.cancel(pending); return }
        val now = System.currentTimeMillis()
        val on = isOn(minuteOfDay(now), w.start, w.end)
        val last = prefs(c).getInt("${id}_last", -1)
        if (last != (if (on) 1 else 0)) {
            apply(c, on)
            prefs(c).edit().putInt("${id}_last", if (on) 1 else 0).apply()
        }
        // Not a wake-up alarm: with the screen off there is nothing to dim, and it is delivered as soon as the phone wakes.
        val next = nextEdge(now, w.start, w.end)
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExact(AlarmManager.RTC, next, pending)
        else alarms.set(AlarmManager.RTC, next, pending)
    }

    /**
     * Takes over the window of the old root script, wherever it is (in place, or put aside by the rootless mode), and
     * removes the script. Does nothing where it cannot be read. Blocking.
     */
    fun migrate(c: Context) {
        if (prefs(c).getBoolean("${id}_migrated", false)) return
        for (dir in listOf("/data/adb/service.d", WorkModeSwitcher.PAUSED)) {
            val text = AssetInstaller.readFile("$dir/$oldScript")
            val start = minutes(text, "START_MINUTES") ?: continue
            val end = minutes(text, "END_MINUTES") ?: continue
            RootShell.run("kill \$(pgrep -f $oldScript) 2>/dev/null; rm -f '$dir/$oldScript'")
            set(c, Window(true, start, end))
            break
        }
        // Without root a missing script and an unreadable one look the same: look again next time.
        if (WorkMode.current == WorkMode.ROOT && RootShell.isRootAvailable()) prefs(c).edit().putBoolean("${id}_migrated", true).apply()
    }

    companion object {
        const val ACTION_TICK = "com.kgr.q25toolbox.DAILY_TICK"
        const val DEFAULT_START = 22 * 60
        const val DEFAULT_END = 7 * 60

        val EXTRA_DIM = DailySchedule("extra_dim", "extra_dim_schedule.sh", 1) { _, on -> ExtraDimController.setActivated(on) }
        val BES_LOUDNESS = DailySchedule("besloudness", "besloudness_schedule.sh", 2) { c, on -> BesLoudnessController.setEnabled(c, on) }
        val all = listOf(EXTRA_DIM, BES_LOUDNESS)

        internal fun minutes(script: String, name: String): Int? =
            Regex("""(?m)^\s*$name=(\d+)""").find(script)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..1439 }

        private fun minuteOfDay(ms: Long, zone: ZoneId = ZoneId.systemDefault()) =
            Instant.ofEpochMilli(ms).atZone(zone).let { it.hour * 60 + it.minute }

        /** Whether [minute] of the day is inside the window, which may cross midnight. Equal ends mean all day. */
        internal fun isOn(minute: Int, start: Int, end: Int): Boolean =
            if (start < end) minute in start until end else minute >= start || minute < end

        /** The next moment after [now] at which the clock shows one of the two times. */
        internal fun nextEdge(now: Long, start: Int, end: Int, zone: ZoneId = ZoneId.systemDefault()): Long {
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return (0L..1L).flatMap { d -> listOf(start, end).map { m -> today.plusDays(d).atTime(m / 60, m % 60).atZone(zone).toInstant().toEpochMilli() } }
                .filter { it > now }.min()
        }
    }
}
