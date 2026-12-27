package com.kgr.q25toolbox.core

import android.content.Intent
import android.os.IBinder
import com.topjohnwu.superuser.ipc.RootService

/** Hosts [ShellService] in a root process, for the root work mode. libsu starts it itself: no manifest entry. */
class RootShellService : RootService() {
    override fun onBind(intent: Intent): IBinder = ShellService()
}
