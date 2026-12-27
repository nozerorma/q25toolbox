package com.kgr.q25toolbox.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.kgr.q25toolbox.modules.AirplaneScheduler
import com.kgr.q25toolbox.modules.DailySchedule
import com.kgr.q25toolbox.modules.GmsSensorGuardController
import com.kgr.q25toolbox.modules.IdleOff

/**
 * Entry point for everything that can move a schedule boundary: the alarm itself, a reboot, an app update (alarms are
 * dropped on both) and clock / timezone changes. All of them just re-run the schedules ([AirplaneScheduler] and
 * [DailySchedule]), which work from the current time, so none needs its own handling. The alarms of [IdleOff] end here too.
 */
class AirplaneSchedulerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val airplane = AirplaneScheduler.load(context).any { it.enabled }
        val daily = DailySchedule.all.filter { it.get(context).enabled }
        // The end of an idle timeout; the block on Play services is lost at each boot.
        val idle = IdleOff.all.filter { it.action == intent.action }
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
        if (!airplane && daily.isEmpty() && idle.isEmpty() && !boot) return
        // The work blocks: leave the main thread, and keep the receiver alive until it finishes.
        val result = goAsync()
        val c = context.applicationContext
        Thread {
            try {
                if (idle.isNotEmpty()) { idle.forEach { it.check(c) }; return@Thread }
                daily.forEach { it.refresh(c) }
                if (airplane) AirplaneScheduler.refresh(c)
                if (boot) GmsSensorGuardController.reapply(c)
            } finally {
                result.finish()
            }
        }.start()
    }
}
