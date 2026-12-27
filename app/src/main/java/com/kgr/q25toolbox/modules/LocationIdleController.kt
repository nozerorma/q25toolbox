package com.kgr.q25toolbox.modules

import android.content.Context
import android.location.LocationManager
import android.provider.Settings
import android.util.Log
import com.kgr.q25toolbox.core.SystemDump
import com.kgr.q25toolbox.core.SystemSettings

/**
 * Switches Location off when the GPS has not been used for a while. Play services keeps low-power requests open all day,
 * so those do not count. Android itself records since when the GPS receiver is stopped and how long each app has had it
 * running, so one look at the end of the timeout is enough. Reading that record ([SystemDump]) and switching off
 * ([SystemSettings]) take permissions the shell grants once; after that neither root nor Shizuku.
 */
object LocationIdleController : IdleOff("location", "location_idle.sh", 4) {

    /** GPS time within one timeout that still counts as unused: launchers and widgets ask for a second or two now and then. */
    private const val MIN_USE_MS = 60_000L
    private const val KEY_BASELINE = "location_gps_total"

    override fun granted(c: Context) = SystemSettings.canWriteSecure() && SystemDump.LOCATION.granted()

    override fun grant(c: Context) {
        SystemSettings.ensureGranted()
        SystemDump.LOCATION.grant()
    }

    override fun isOn(c: Context) = c.getSystemService(LocationManager::class.java).isLocationEnabled

    override fun onStart(c: Context) { readUse()?.let { saveBaseline(c, it) } }

    private fun saveBaseline(c: Context, use: GpsUse) = prefs(c).edit().putLong(KEY_BASELINE, use.totalMs).apply()

    override fun waitMore(c: Context, timeoutMs: Long): Long? {
        // Unreadable: do not switch off blindly, look again later.
        val use = readUse() ?: return timeoutMs
        val more = waitMore(use, prefs(c).getLong(KEY_BASELINE, -1), timeoutMs)
        saveBaseline(c, use)
        return more
    }

    override fun switchOff(c: Context) = SystemSettings.put(SystemSettings.Table.SECURE, "location_mode", Settings.Secure.LOCATION_MODE_OFF)

    /** [sinceChangeMs]: since the receiver last started or stopped, null if not told. [totalMs]: all apps' GPS time, -1 if not told. */
    internal data class GpsUse(val running: Boolean, val sinceChangeMs: Long?, val totalMs: Long)

    internal fun readUse(): GpsUse? = parse(SystemDump.LOCATION.run("Historical Aggregate")).also { Log.i("Q25Toolbox", "idleOff location: $it") }

    internal fun waitMore(use: GpsUse, baselineMs: Long, timeoutMs: Long): Long {
        if (use.running) return timeoutMs
        val stoppedFor = use.sinceChangeMs ?: 0
        val unused = stoppedFor >= timeoutMs ||
            (baselineMs >= 0 && use.totalMs >= baselineMs && use.totalMs - baselineMs < MIN_USE_MS)
        return if (unused) 0 else (timeoutMs - stoppedFor).coerceAtLeast(60_000)
    }

    /** Reads `dumpsys location`; null when it does not mention the GPS receiver. */
    internal fun parse(dump: String): GpsUse? {
        val state = Regex("""mStarted=(true|false)(?:\s*\(changed (\S+) ago\))?""").find(dump) ?: return null
        val history = dump.substringAfter("Historical Aggregate Location Provider Data:", "").lines().drop(1)
        // The section's providers are indented by four spaces, the apps under each by more.
        val gps = history.takeWhile { it.startsWith("    ") }.dropWhile { it.trim() != "gps:" }.drop(1).takeWhile { it.startsWith("     ") }
        val times = gps.mapNotNull { Regex("""duration = [^/]+/([^/,]+)""").find(it)?.groupValues?.get(1) }
        return GpsUse(
            state.groupValues[1] == "true",
            state.groupValues[2].ifEmpty { null }?.let(::duration),
            if (history.isEmpty()) -1 else times.sumOf(::duration)
        )
    }

    /** Android's own notation, such as `+16h6m57s762ms`. */
    internal fun duration(s: String): Long = Regex("""(\d+)(ms|d|h|m|s)""").findAll(s).sumOf {
        it.groupValues[1].toLong() * when (it.groupValues[2]) { "d" -> 86_400_000L; "h" -> 3_600_000L; "m" -> 60_000L; "s" -> 1000L; else -> 1L }
    }
}
