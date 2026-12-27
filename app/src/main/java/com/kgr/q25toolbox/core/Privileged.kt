package com.kgr.q25toolbox.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The privileged process of the current [WorkMode], for things that need more than a shell command. It stays up once
 * used, so only the first call pays for starting it.
 */
object Privileged {
    private const val BIND_TIMEOUT_S = 8L

    @Volatile private var root: IShellService? = null

    /** Blocking; never on the main thread. Null when there are no privileges right now. */
    fun service(context: Context): IShellService? = try {
        if (WorkMode.current == WorkMode.ROOTLESS) ShizukuShell.connect() else rootService(context.applicationContext)
    } catch (t: Throwable) {
        Log.w("Q25Toolbox", "Privileged: no service", t)
        null
    }

    /** Ends every root process of this app; used when leaving the root mode. */
    @Synchronized
    fun closeRoot(context: Context) {
        root = null
        val intent = Intent(context.applicationContext, RootShellService::class.java)
        Handler(Looper.getMainLooper()).post { runCatching { RootService.stop(intent) } }
        runCatching { Shell.getCachedShell()?.close() }
    }

    @Synchronized
    private fun rootService(context: Context): IShellService? {
        root?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper() || !RootShell.isRootAvailable()) return null
        val latch = CountDownLatch(1)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                root = binder?.let { IShellService.Stub.asInterface(it) }
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) { root = null }
        }
        Handler(Looper.getMainLooper()).post { RootService.bind(Intent(context, RootShellService::class.java), connection) }
        latch.await(BIND_TIMEOUT_S, TimeUnit.SECONDS)
        return root
    }
}
