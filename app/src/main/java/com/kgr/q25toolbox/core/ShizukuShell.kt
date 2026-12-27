package com.kgr.q25toolbox.core

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import rikka.shizuku.Shizuku
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Shell commands through Shizuku, for the rootless work mode. */
object ShizukuShell {

    enum class State { NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }

    private const val TAG = "Q25Toolbox"
    private const val MANAGER = "moe.shizuku.privileged.api"
    private const val BIND_TIMEOUT_S = 8L

    @Volatile private var service: IShellService? = null
    @Volatile private var waiting: CountDownLatch? = null

    fun state(context: Context): State = when {
        Shizuku.pingBinder() ->
            if (runCatching { Shizuku.checkSelfPermission() }.getOrNull() == PackageManager.PERMISSION_GRANTED) State.READY
            else State.NO_PERMISSION
        runCatching { context.packageManager.getPackageInfo(MANAGER, 0) }.isSuccess -> State.NOT_RUNNING
        else -> State.NOT_INSTALLED
    }

    fun requestPermission() = runCatching { Shizuku.requestPermission(1) }

    fun openManager(context: Context) {
        val intent = context.packageManager.getLaunchIntentForPackage(MANAGER)
            ?: android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/"))
        runCatching { context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = binder?.takeIf { it.pingBinder() }?.let { IShellService.Stub.asInterface(it) }
            waiting?.countDown()
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null }
    }

    /** Blocking; null when Shizuku is not running or not allowed. */
    @Synchronized
    internal fun connect(): IShellService? {
        service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return null
        // The connection is delivered on the main thread, so waiting for it there would never end.
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val latch = CountDownLatch(1).also { waiting = it }
        val args = Shizuku.UserServiceArgs(ComponentName(WorkMode.packageName, ShellService::class.java.name))
            .daemon(false).processNameSuffix("shell").version(WorkMode.versionCode)
        Shizuku.bindUserService(args, connection)
        latch.await(BIND_TIMEOUT_S, TimeUnit.SECONDS)
        return service
    }

    /** Blocking; never on the main thread. A failed result when Shizuku is not running or not allowed. */
    fun run(cmd: String): ShellResult = try {
        val s = connect()
        if (s == null) ShellResult(false, emptyList())
        else ShellService.parse(ParcelFileDescriptor.AutoCloseInputStream(s.run(cmd)).use { it.readBytes().toString(Charsets.UTF_8) })
    } catch (t: Throwable) {
        Log.w(TAG, "ShizukuShell: command failed", t)
        ShellResult(false, emptyList())
    }
}
