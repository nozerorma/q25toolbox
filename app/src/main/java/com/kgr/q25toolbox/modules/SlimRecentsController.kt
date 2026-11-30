package com.kgr.q25toolbox.modules

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Process
import android.util.Base64
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.service.Q25AccessibilityService

/**
 * Standalone Recents for the two overlay modes - "Slim List" (thumbnail-free
 * vertical list) and "Masonry" (the same list with each row carrying its app's
 * last snapshot and a staggered height). Both are entirely independent of the
 * launcher's own RecentsView - unlike Grid (see
 * [com.kgr.q25toolbox.xposed.RecentsHookInit]) - reading live task state via
 * root `dumpsys activity recents`, snapshots straight off the system snapshot
 * cache, and switching tasks via a plain `am start`. Nothing to hook, no
 * launcher-crash risk.
 *
 * Resume-not-restart: verified on-device that `am start -n <component>
 * -f 0x00020000` (Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) brings an existing
 * task to front in place rather than recreating its top activity, so long as
 * <component> is the task's *current* top activity - not necessarily the
 * task's root/launch intent, which `dumpsys`'s own `mActivityComponent=` /
 * `intent=` fields describe instead. The top activity is the last entry in
 * that task's `Activities=[...]` line.
 */
object SlimRecentsController {

    data class SlimTask(
        val taskId: Int,
        val packageName: String,
        /** The task's current top activity, e.g. "com.foo.bar/.MainActivity" - what gets passed to `am start -n`. */
        val topComponent: String,
        /** `am stack remove` takes the ROOT task id (== taskId for ordinary tasks, but not in split-screen). */
        val rootTaskId: Int,
        val label: String,
        val icon: Drawable?,
    )

    private val ROOT_TASK_ID = Regex("""rootTaskId=(\d+)""")
    private val TASK_HEADER = Regex("""Task\{[0-9a-f]+ #(\d+) type=(\S+)""")
    private val ACTIVITY_RECORD = Regex("""ActivityRecord\{\S+ u\d+ ([\w.]+/[\w.${'$'}]+) t\d+\}""")

    private val EXCLUDED_PACKAGES = setOf(
        "com.android.launcher3",
        "org.lineageos.trebuchet",
    )

    /** Package of whatever launcher is the current HOME (Launcher3, Trebuchet, Lawnchair, ...). */
    private fun homePackage(pm: PackageManager): String? = runCatching {
        pm.resolveActivity(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY
        )?.activityInfo?.packageName
    }.getOrNull()

    /**
     * `type=` values seen in real dumps on this build: `standard` for a task
     * that's been the foreground task this boot session, `undefined` for a
     * perfectly normal app task that's just sitting cold since before the
     * last boot (no live Activities, restored from the persisted task list -
     * this is also why resuming one of these necessarily launches fresh
     * rather than resuming: there's no process behind it to reorder to
     * front). Only `home`/`recents` are the launcher's own non-app entries
     * and worth excluding by type; everything else - `standard` and
     * `undefined` alike - is a real switchable app task.
     */
    private val EXCLUDED_TYPES = setOf("home", "recents")

    /**
     * Live, ordered (most-recent-first, matching the dump's own order) list of
     * switchable tasks. `type=standard` already excludes home/recents/assistant
     * entries; [EXCLUDED_PACKAGES] is dropped as a second belt-and-braces filter
     * in case a ROM variant reports those differently. This app's own task is
     * intentionally included - Slim List is a standalone overlay that can be
     * triggered while any app (including this app itself) is foreground, so K2TB
     * is just as switchable-to as anything else. Blocking (runs a root shell
     * command) - call off the main thread.
     */
    fun listTasks(context: Context): List<SlimTask> {
        val dump = RootShell.run("dumpsys activity recents").outString
        val chunks = splitIntoTaskChunks(dump)
        val pm = context.packageManager
        val home = homePackage(pm)

        val out = ArrayList<SlimTask>(chunks.size)
        for (chunk in chunks) {
            val header = chunk.first()
            val m = TASK_HEADER.find(header) ?: continue
            val taskId = m.groupValues[1].toIntOrNull() ?: continue
            if (m.groupValues[2] in EXCLUDED_TYPES) continue

            val topComponent = topComponentOf(chunk) ?: continue
            val pkg = topComponent.substringBefore("/")
            if (pkg.isEmpty() || pkg in EXCLUDED_PACKAGES || pkg == home) continue

            val (label, icon) = labelAndIcon(pm, pkg)
            val rootId = chunk.firstNotNullOfOrNull { ROOT_TASK_ID.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: taskId
            out.add(SlimTask(taskId, pkg, topComponent, rootId, label, icon))
        }
        return out
    }

    /**
     * Bring [task] to front without recreating it - see class doc for why
     * this specific flag. Blocking - call off the main thread.
     */
    fun resumeTask(task: SlimTask) {
        RootShell.run("am start -n ${task.topComponent} -f 0x00020000")
    }

    /**
     * Removes [task] from the recents list outright - not just killing its
     * process. Confirmed on-device: `am force-stop` only kills the process
     * and leaves the task record in `dumpsys activity recents` untouched
     * (proven by the dump itself: several real tasks sit there with zero live
     * process at all). `am stack remove <rootTaskId>` actually deletes the task
     * record, verified by diffing the dump before/after. Also better than
     * force-stop alone for a package with multiple simultaneous tasks: this
     * targets one task by ID rather than closing all of that package's tasks
     * at once. Chains a force-stop afterward too - unconfirmed whether
     * `stack remove` alone also kills the process or could leave it as a
     * background orphan; the force-stop is a no-op if the process already
     * exited on its own. Blocking - call off the main thread.
     */
    fun dismissTask(task: SlimTask, spared: String? = null) {
        // A force-stop of this app switches its accessibility service off (Android drops the services of a force-stopped
        // package), so a spared package only has its task record removed.
        val stop = if (task.packageName == spared) "" else " ; am force-stop ${task.packageName}"
        RootShell.run("am stack remove ${task.rootTaskId}$stop")
    }

    /** Removes every listed task in one shell round-trip. The [spared] package is left alone (its card stays). */
    fun dismissAll(tasks: List<SlimTask>, spared: String? = null) {
        val todo = tasks.filter { it.packageName != spared }
        if (todo.isEmpty()) return
        val cmd = todo.joinToString(" ; ") { "am stack remove ${it.rootTaskId} ; am force-stop ${it.packageName}" }
        RootShell.run(cmd)
    }

    /** Keep Toolbox running when apps are closed from our Recents (Close all, or dismissing its own card). */
    const val KEY_KEEP_TOOLBOX = "recents_keep_toolbox"

    fun keepToolbox(sp: SharedPreferences): Boolean = sp.getBoolean(KEY_KEEP_TOOLBOX, true)

    /** The package Close all and the dismiss gesture must not force-stop, or null when the user turned that off. */
    fun sparedPackage(context: android.content.Context): String? {
        val sp = context.getSharedPreferences(com.kgr.q25toolbox.service.Q25AccessibilityService.PREFS, android.content.Context.MODE_PRIVATE)
        return if (keepToolbox(sp)) context.packageName else null
    }

    // --- snapshots + tile spans (Masonry mode) --------------------

    /**
     * Column span (= a square tile's side, in grid cells) for a tile in the
     * 3-wide quilt: the most recent task ([indexInList] 0) is a 3x3 hero;
     * roughly a third of the rest are 2x2, the others 1x1.
     */
    fun tileSpan(indexInList: Int, taskId: Int): Int = when {
        indexInList == 0 -> 3
        (taskId % 3) == 0 -> 2
        else -> 1
    }

    /**
     * The system task-snapshot cache: `/data/system_ce/<user>/snapshots/`, with
     * `<taskId>.jpg` (full) + `<taskId>_reduced.jpg` (~half res) + a tiny
     * `<taskId>.proto`. These are the exact images the launcher's own Overview
     * renders from - captured when a task is backgrounded. Root-readable
     * (`0600 system:system`, `system_data_file`); confirmed on the Q25's LineageOS 23
     * build, where the files live one level deeper, in a UUID-named subdirectory. `taskId` matches `dumpsys activity recents` 1:1.
     */
    private fun snapshotRoot(): String = "/data/system_ce/${Process.myUid() / 100000}/snapshots"

    /** Directory that actually holds the `<id>_reduced.jpg` files: the root itself on older
     *  builds, a UUID-named subdirectory on Android 16 (picks the one with the newest files). */
    private fun snapshotDir(): String {
        val root = snapshotRoot()
        val found = RootShell.run("ls -td '$root'/*/ 2>/dev/null | head -1").outString.trim().trimEnd('/')
        return found.ifEmpty { root }
    }

    /**
     * Session cache of decoded snapshots, keyed by "taskId:mtime" so a fresh
     * capture invalidates the old bitmap. Recents is opened over and over, so
     * this makes the second+ open of an unchanged task instant.
     */
    // Accessed from the root worker and the UI thread: every access holds the map's lock (a LinkedHashMap is not thread-safe,
    // and an access-ordered one mutates on every read).
    private val snapshotCache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 40
    }

    /**
     * Load each task's reduced snapshot, half-decoded ([inSampleSize] 2 - the
     * cards are small) and cached per id+mtime.
     *
     * Two root steps: a single `stat` for every file's mtime (~50 ms), then
     * `base64` ONLY for the ids not already in [snapshotCache] at that mtime.
     * The common case - reopening Recents with nothing changed - skips the
     * expensive base64 entirely and returns from cache. Blocking - call off the
     * main thread.
     */
    fun loadSnapshots(taskIds: List<Int>): Map<Int, Bitmap> {
        if (taskIds.isEmpty()) return emptyMap()
        val dir = snapshotDir()
        val paths = taskIds.joinToString(" ") { "'$dir/${it}_reduced.jpg'" }

        // id -> mtime, from one stat call.
        val mtimes = HashMap<Int, String>()
        RootShell.run("stat -c '%Y %n' $paths 2>/dev/null").out.forEach { line ->
            val sp = line.indexOf(' '); if (sp < 0) return@forEach
            val id = line.substringAfterLast('/').removeSuffix("_reduced.jpg").toIntOrNull() ?: return@forEach
            mtimes[id] = line.substring(0, sp)
        }

        val result = LinkedHashMap<Int, Bitmap>()
        val misses = ArrayList<Int>()
        for (id in taskIds) {
            val mt = mtimes[id] ?: continue
            val cached = synchronized(snapshotCache) { snapshotCache["$id:$mt"] }
            if (cached != null) result[id] = cached else misses.add(id)
        }
        android.util.Log.d("Q25Toolbox", "loadSnapshots: ${taskIds.size} ids, ${mtimes.size} have files, ${result.size} cached, ${misses.size} to fetch")
        if (misses.isEmpty()) return result

        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        // `base64 -w0` emits no trailing newline - the explicit `echo` after it
        // is the separator, otherwise the next `@id` marker glues onto the blob.
        val script = misses.joinToString("\n") { id ->
            "echo '@$id'; base64 -w0 '$dir/${id}_reduced.jpg' 2>/dev/null; echo"
        }
        val lines = RootShell.run(script).out
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (!line.startsWith("@")) { i++; continue }
            val id = line.substring(1).toIntOrNull()
            val b64 = lines.getOrNull(i + 1)?.takeIf { it.isNotEmpty() && !it.startsWith("@") }
            i += if (b64 != null) 2 else 1
            if (id == null || b64 == null) continue
            runCatching {
                val bytes = Base64.decode(b64, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }.getOrNull()?.let {
                result[id] = it
                mtimes[id]?.let { mt -> synchronized(snapshotCache) { snapshotCache["$id:$mt"] = it } }
            }
        }
        return result
    }

    /**
     * A live screenshot of the current screen, for the "hero" tile - the
     * foreground app has no fresh stored snapshot (those are taken on
     * background) so its stored tile is stale or black. Root `screencap`
     * (the AccessibilityService `takeScreenshot` API needs a capability this
     * service doesn't hold, and `adb`-level screencap is blocked on this ROM;
     * root works). [cropTop] / [cropBottom] px trim the status bar and, if it's
     * up, the toolbelt strip. Half-decoded. `null` on any failure. Blocking.
     */
    fun captureScreen(cropTop: Int, cropBottom: Int): Bitmap? = runCatching {
        val b64 = RootShell.run("screencap -p 2>/dev/null | base64 -w0").outString.trim()
        if (b64.isEmpty()) return null
        val bytes = Base64.decode(b64, Base64.NO_WRAP)
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return null
        val t = (cropTop / 2).coerceIn(0, full.height - 1)
        val b = (cropBottom / 2).coerceIn(0, full.height - 1 - t)
        if (t == 0 && b == 0) full
        else Bitmap.createBitmap(full, 0, t, full.width, (full.height - t - b).coerceAtLeast(1))
    }.getOrNull()

    // --- overlay scrim appearance (Slim List / Masonry background) --------
    //
    // In-process only - unlike RecentsTweaksController's GRID/STOCK scrim (a
    // Settings.Global key written with root and read by the launcher hook),
    // this scrim is painted directly by SlimRecentsOverlayController in this
    // same process, so a plain SharedPreferences round-trip is enough. Shares the
    // accessibility service's own prefs file ("q25tweaks").

    /** 0 = fixed near-black (today's look), 1 = follows Material You. */
    const val KEY_SCRIM_COLOR_MODE = "recents_slim_scrim_color_mode"

    /** Scrim opacity, percent 0-100. Default 78 reproduces the previous
     *  hardcoded Color.argb(200, 0, 0, 0) (200/255 ≈ 78%) unchanged. */
    const val KEY_SCRIM_OPACITY = "recents_slim_scrim_opacity"

    /** Blur behind the overlay, percent 0-100 (0 = off). Needs cross-window blur support (Android 12+). */
    const val KEY_SCRIM_BLUR = "recents_slim_scrim_blur"

    fun scrimBlurPercent(sp: SharedPreferences): Int =
        sp.getInt(KEY_SCRIM_BLUR, 0).coerceIn(0, 100)

    /** Blur radius in px for the overlay window: 1% = 1dp, so 100% is a 100dp radius. */
    fun scrimBlurRadiusPx(context: Context): Int =
        (scrimBlurPercent(prefs(context)) * context.resources.displayMetrics.density).toInt()

    /** Open/close animation length as a percent of the built-in base (0 = no animation). */
    const val KEY_ANIM_DURATION = "recents_slim_anim_duration"

    fun animDurationPercent(sp: SharedPreferences): Int =
        sp.getInt(KEY_ANIM_DURATION, 100).coerceIn(0, 200)

    /** Tile corner radius in dp for the standalone Grid (default matches the launcher's rounded cards). */
    const val KEY_GRID_CORNER_DP = "recents_grid_corner_dp"

    /** Tile corner radius in dp for the Masonry quilt (default 0 = the original square tiles). */
    const val KEY_QUILT_CORNER_DP = "recents_quilt_corner_dp"

    const val MAX_CORNER_DP = 40

    fun gridCornerDp(sp: SharedPreferences): Int = sp.getInt(KEY_GRID_CORNER_DP, 22).coerceIn(0, MAX_CORNER_DP)
    fun quiltCornerDp(sp: SharedPreferences): Int = sp.getInt(KEY_QUILT_CORNER_DP, 0).coerceIn(0, MAX_CORNER_DP)

    fun gridCornerPx(context: Context): Int =
        (gridCornerDp(prefs(context)) * context.resources.displayMetrics.density).toInt()

    fun quiltCornerPx(context: Context): Int =
        (quiltCornerDp(prefs(context)) * context.resources.displayMetrics.density).toInt()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(Q25AccessibilityService.PREFS, Context.MODE_PRIVATE)

    fun scrimColorMode(sp: SharedPreferences): Int =
        sp.getInt(KEY_SCRIM_COLOR_MODE, 0).coerceIn(0, 1)

    fun scrimOpacityPercent(sp: SharedPreferences): Int =
        sp.getInt(KEY_SCRIM_OPACITY, 78).coerceIn(15, 100)

    /**
     * The full-screen scrim colour behind the Slim List / Masonry rows, with
     * [scrimOpacityPercent] already applied to the alpha channel. Called from
     * the accessibility service context, same as the Ticker's colour resolver.
     */
    fun scrimColor(context: Context): Int {
        val sp = prefs(context)
        val baseRgb = when (scrimColorMode(sp)) {
            1 -> {
                val night = (context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                try {
                    context.getColor(
                        if (night) android.R.color.system_neutral1_900
                        else android.R.color.system_neutral1_50
                    )
                } catch (_: Throwable) {
                    Color.BLACK
                }
            }
            else -> Color.BLACK
        }
        val alpha = (255 * scrimOpacityPercent(sp) / 100f).toInt().coerceIn(0, 255)
        return Color.argb(alpha, Color.red(baseRgb), Color.green(baseRgb), Color.blue(baseRgb))
    }

    // --- per-app banner colour ------------------------------------

    // Concurrent: primed from the Recents worker, read from the main thread while the cards are built.
    private val bannerColorCache = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val DEFAULT_BANNER = Color.rgb(38, 38, 38)

    /**
     * Warms [bannerColor] for every task off the main thread. Each miss is a Palette pass (~3-10 ms) that would
     * otherwise land on the main thread while the cards are built. Call from the worker before showing the overlay.
     */
    fun primeBannerColors(tasks: List<SlimTask>) {
        tasks.forEach { bannerColor(it.packageName, it.icon) }
    }

    /**
     * A muted, desaturated colour drawn from the app's icon - the card's
     * name-strip background. Same approach as the Ticker's app-icon colour mode
     * ([TickerColorResolver]): Palette dominant swatch, saturation capped, held
     * in a dark-but-not-black lightness band so white text stays readable.
     * Cached per package. Uses the already-loaded [SlimTask.icon] so it's a
     * ~3 ms Palette pass, cheap enough to call while building the row.
     */
    fun bannerColor(packageName: String, icon: Drawable?): Int =
        bannerColorCache.getOrPut(packageName) {
            runCatching {
                val bmp = (icon ?: return@runCatching DEFAULT_BANNER).toBitmap(width = 48, height = 48)
                val rgb = Palette.from(bmp).generate().let {
                    it.dominantSwatch?.rgb ?: it.vibrantSwatch?.rgb ?: it.mutedSwatch?.rgb
                } ?: return@runCatching DEFAULT_BANNER
                val hsl = FloatArray(3)
                ColorUtils.colorToHSL(rgb, hsl)
                hsl[1] = hsl[1].coerceAtMost(0.38f)
                hsl[2] = hsl[2].coerceIn(0.20f, 0.34f)
                ColorUtils.HSLToColor(hsl)
            }.getOrDefault(DEFAULT_BANNER)
        }

    // --- parsing ------------------------------------------------------

    private fun splitIntoTaskChunks(dump: String): List<List<String>> {
        val chunks = mutableListOf<MutableList<String>>()
        for (line in dump.lineSequence()) {
            if (line.trimStart().startsWith("* Recent #")) {
                chunks.add(mutableListOf(line))
            } else if (chunks.isNotEmpty()) {
                chunks.last().add(line)
            }
        }
        return chunks
    }

    /** The task's current top activity: last entry in `Activities=[...]`, falling back to `mActivityComponent=`. */
    private fun topComponentOf(chunk: List<String>): String? {
        val activitiesLine = chunk.firstOrNull { it.trimStart().startsWith("Activities=[") }
        val fromActivities = activitiesLine
            ?.let { line -> ACTIVITY_RECORD.findAll(line).map { it.groupValues[1] }.lastOrNull() }
        if (fromActivities != null) return fromActivities

        return chunk.firstOrNull { it.trimStart().startsWith("mActivityComponent=") }
            ?.substringAfter("mActivityComponent=")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    // Label + icon per package (getApplicationIcon inflates the adaptive icon, a measurable slice of listTasks).
    // Keyed by the package's lastUpdateTime so an app update refreshes its entry; a locale change does not
    // (the label stays until the service restarts).
    private class LabelIcon(val stamp: Long, val label: String, val icon: Drawable?)
    private val labelIconCache = java.util.concurrent.ConcurrentHashMap<String, LabelIcon>()

    private fun labelAndIcon(pm: PackageManager, pkg: String): Pair<String, Drawable?> {
        val stamp = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrDefault(0L)
        labelIconCache[pkg]?.let { if (it.stamp == stamp) return it.label to it.icon }
        val (label, icon) = runCatching {
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString() to pm.getApplicationIcon(ai)
        }.getOrElse { pkg to null }
        labelIconCache[pkg] = LabelIcon(stamp, label, icon)
        return label to icon
    }
}
