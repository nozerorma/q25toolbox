package com.kgr.q25toolbox

import android.app.Application
import com.kgr.q25toolbox.core.ShizukuShell
import com.kgr.q25toolbox.core.SystemSettings
import com.kgr.q25toolbox.core.WorkMode
import com.kgr.q25toolbox.modules.IdleOff
import com.kgr.q25toolbox.modules.WorkModeSwitcher
import com.kgr.q25toolbox.receiver.IdleReceiver
import rikka.shizuku.Shizuku

class Q25App : Application() {
    override fun onCreate() {
        super.onCreate()
        WorkMode.init(this)
        SystemSettings.init(this)
        // After a reboot, an update or a stopped process: the timeouts go on, and their events are heard again.
        IdleReceiver.register(this)
        Thread { IdleOff.all.forEach { it.ensure(this) } }.start()
        // Shizuku has to be started again after each reboot, often later than this app: catch up when it appears.
        Shizuku.addBinderReceivedListenerSticky {
            if (WorkMode.current == WorkMode.ROOTLESS && ShizukuShell.state(this) == ShizukuShell.State.READY) {
                Thread { WorkModeSwitcher.reapply(this) }.start()
            }
        }
    }
}
