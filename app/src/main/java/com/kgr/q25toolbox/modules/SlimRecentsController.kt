package com.kgr.q25toolbox.modules

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Process
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import com.kgr.q25toolbox.core.IShellService
import com.kgr.q25toolbox.core.Privileged
import com.kgr.q25toolbox.core.TaskCalls
import com.kgr.q25toolbox.service.Q25AccessibilityService

/**
 * Data and actions of our own Recents overlays (Slim List, Masonry, Grid). The task list, the thumbnails and the
 * switching are the system's, asked for directly ([IShellService], [com.kgr.q25toolbox.core.TaskCalls]), so they work
 * the same with root and with Shizuku. No launcher is hooked.
 */
object SlimRecentsController {

    data class SlimTask(
        val taskId: Int,
        val packageName: String,
        val label: String,
        val icon: Drawable?,
    )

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

    private val userId = Process.myUid() / 100000

    @Volatile private var service: IShellService? = null

    /** Starts the privileged process ahead of the first use. Blocking. False when there are no privileges right now. */
    fun prepare(context: Context): Boolean {
        service = Privileged.service(context)
        return service != null
    }

    /**
     * Switchable tasks, newest first. This app is listed like any other: the overlay can be opened over it too. Null
     * when there are no privileges right now (Shizuku not started). Blocking.
     */
    fun listTasks(context: Context): List<SlimTask>? {
        if (!prepare(context)) return null
        val pm = context.packageManager
        val home = homePackage(pm)
        val found = runCatching { service?.tasks(userId) }.getOrNull() // null too if the process has just died
        return found?.mapNotNull { t ->
            val pkg = t.getString(TaskCalls.COMPONENT)?.substringBefore("/").orEmpty()
            if (pkg.isEmpty() || pkg in EXCLUDED_PACKAGES || pkg == home) return@mapNotNull null
            val (label, icon) = labelAndIcon(pm, pkg)
            SlimTask(t.getInt(TaskCalls.ID), pkg, label, icon)
        }
    }

    /** Brings [task] to the front as the user left it. Blocking. */
    fun resumeTask(task: SlimTask) {
        if (runCatching { service?.openTask(task.taskId) }.getOrNull() != true) android.util.Log.w("Q25Toolbox", "resumeTask: ${task.packageName} could not be opened")
    }

    /** Only their task is removed. Stopping Settings cancels the hourly job that records battery use per app. */
    private val NEVER_STOPPED = setOf("com.android.settings")

    /**
     * Closes [task]: removes it from Recents and force-stops its app. [spared] only has its task removed: force-stopping
     * this app would switch its accessibility service off. Blocking.
     */
    fun dismissTask(task: SlimTask, spared: String? = null) {
        val stop = if (task.packageName == spared || task.packageName in NEVER_STOPPED) emptyArray() else arrayOf(task.packageName)
        service?.closeTasks(intArrayOf(task.taskId), stop, userId)
    }

    /** Closes every listed task. The [spared] package is left alone (its card stays). Blocking. */
    fun dismissAll(tasks: List<SlimTask>, spared: String? = null) {
        val todo = tasks.filter { it.packageName != spared }
        if (todo.isEmpty()) return
        service?.closeTasks(todo.map { it.taskId }.toIntArray(), todo.map { it.packageName }.distinct().filter { it !in NEVER_STOPPED }.toTypedArray(), userId)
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

    private class Thumb(val snapshotId: Long, val bitmap: Bitmap)

    // Recents is opened over and over with most tasks unchanged. Touched by the worker only.
    private val thumbs = HashMap<Int, Thumb>()

    /** Hands the system's thumbnails of [taskIds] to [onBatch] a few at a time, as they arrive. Blocking. */
    fun loadSnapshots(taskIds: List<Int>, onBatch: (Map<Int, Bitmap>) -> Unit) {
        val s = service ?: return
        val t0 = android.os.SystemClock.elapsedRealtime()
        thumbs.keys.retainAll(taskIds.toSet())
        var sent = 0
        var fetched = 0
        for (ids in taskIds.chunked(4)) {
            val batch = LinkedHashMap<Int, Bitmap>()
            for (id in ids) {
                val known = thumbs[id]
                val r = runCatching { s.snapshot(id, known?.snapshotId ?: 0L) }.getOrNull() ?: continue
                val jpeg = r.getByteArray(TaskCalls.JPEG)
                val bmp = if (jpeg == null) known?.bitmap else BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)?.also {
                    fetched++
                    thumbs[id] = Thumb(r.getLong(TaskCalls.SNAPSHOT_ID), it)
                }
                if (bmp != null) batch[id] = bmp
            }
            if (batch.isNotEmpty()) { sent += batch.size; onBatch(batch) }
        }
        android.util.Log.d("Q25Toolbox", "loadSnapshots: $sent of ${taskIds.size} ($fetched new) in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }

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
