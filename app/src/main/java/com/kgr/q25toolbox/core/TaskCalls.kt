package com.kgr.q25toolbox.core

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.Bundle
import android.os.IBinder
import java.io.ByteArrayOutputStream
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * The task list, thumbnails and switching of the system's own Recents, through its hidden interfaces. Only works in the
 * privileged process of [IShellService]; root and the shell user are both allowed to make these calls.
 */
internal object TaskCalls {
    const val ID = "id"
    const val COMPONENT = "component"
    const val SNAPSHOT_ID = "snapshot"
    const val JPEG = "jpeg"

    private const val MAX_TASKS = 60
    private const val RECENT_IGNORE_UNAVAILABLE = 2
    private const val TYPE_UNDEFINED = 0
    private const val TYPE_STANDARD = 1
    private const val LOW_RESOLUTION = 2

    private fun service(name: String, stub: String): Any {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name)
        return Class.forName(stub).getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    private val tasks by lazy { service("activity_task", "android.app.IActivityTaskManager\$Stub") }
    private val activities by lazy { service("activity", "android.app.IActivityManager\$Stub") }

    private fun method(target: Any, name: String): Method? = target.javaClass.methods.firstOrNull { it.name == name }

    private inline fun <T> unwrapped(block: () -> T): T = try { block() } catch (e: InvocationTargetException) { throw e.targetException }

    /** Newest first. Home and the system's own Recents are left out; an app not used since the last boot has no type yet. */
    fun list(userId: Int): List<Bundle> = unwrapped {
        val slice = method(tasks, "getRecentTasks")!!.invoke(tasks, MAX_TASKS, RECENT_IGNORE_UNAVAILABLE, userId)!!
        val infos = slice.javaClass.getMethod("getList").invoke(slice) as List<*>
        infos.filterIsInstance<ActivityManager.RecentTaskInfo>().mapNotNull { t ->
            if (activityType(t) != TYPE_STANDARD && activityType(t) != TYPE_UNDEFINED) return@mapNotNull null
            @Suppress("DEPRECATION") val base: Intent? = t.baseIntent
            val component: ComponentName = t.topActivity ?: t.baseActivity ?: base?.component ?: return@mapNotNull null
            Bundle().apply { putInt(ID, t.taskId); putString(COMPONENT, component.flattenToShortString()) }
        }
    }

    private fun activityType(t: ActivityManager.RecentTaskInfo): Int = try {
        // TaskInfo.configuration.windowConfiguration.activityType; not in the SDK.
        val conf = t.javaClass.getField("configuration").get(t)!!
        val win = conf.javaClass.getField("windowConfiguration").get(conf)!!
        win.javaClass.getMethod("getActivityType").invoke(win) as Int
    } catch (_: ReflectiveOperationException) { TYPE_UNDEFINED }

    /**
     * The picture the system took when the task last left the screen (its reduced version), or null. Sent as a JPEG:
     * SELinux does not let the app map the shared memory a Bitmap would travel in. Reading it back from the graphics
     * chip is the slow part, so that is skipped when the caller already has it ([knownId]).
     */
    fun snapshot(taskId: Int, knownId: Long): Bundle? = unwrapped {
        val s = rawSnapshot(taskId) ?: return null
        val id = method0(s, "getId") as? Long ?: 0L
        val out = Bundle().apply { putLong(SNAPSHOT_ID, id) }
        if (id != 0L && id == knownId) return out
        val hw = method0(s, "wrapToBitmap") as? Bitmap ?: run {
            val buffer = method0(s, "getHardwareBuffer") as? HardwareBuffer ?: return null
            Bitmap.wrapHardwareBuffer(buffer, method0(s, "getColorSpace") as? ColorSpace)
        }
        val copy = hw?.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val jpeg = ByteArrayOutputStream()
        copy.compress(Bitmap.CompressFormat.JPEG, 85, jpeg)
        copy.recycle()
        out.apply { putByteArray(JPEG, jpeg.toByteArray()) }
    }

    private fun method0(target: Any, name: String): Any? =
        target.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == 0 }?.invoke(target)

    private fun rawSnapshot(taskId: Int): Any? {
        // Android 17 has a snapshot service of its own: (task, newer than this time, resolution).
        val manager = method0(tasks, "getTaskSnapshotManager")
        if (manager != null) return method(manager, "getTaskSnapshot")!!.invoke(manager, taskId, 0L, LOW_RESOLUTION)
        // Before: (task, low resolution) and, in some versions, a third flag to take one now, which we never want.
        val m = method(tasks, "getTaskSnapshot") ?: return null
        val args = m.parameterTypes.mapIndexed { i, t -> if (t == Int::class.java) taskId else (i == 1) as Any }
        return m.invoke(tasks, *args.toTypedArray())
    }

    /** Brings the task to the front as it was, or restarts its app if the process is gone. */
    fun open(taskId: Int): Boolean = unwrapped {
        method(tasks, "startActivityFromRecents")!!.invoke(tasks, taskId, null) as Int >= 0
    }

    /** Removes the tasks from Recents and stops [stopPackages]. */
    fun close(taskIds: IntArray, stopPackages: Array<String>, userId: Int) {
        val remove = method(tasks, "removeTask")!!
        for (id in taskIds) runCatching { remove.invoke(tasks, id) }
        val stop = activities.javaClass.getMethod("forceStopPackage", String::class.java, Int::class.java)
        for (p in stopPackages) runCatching { stop.invoke(activities, p, userId) }
    }
}
