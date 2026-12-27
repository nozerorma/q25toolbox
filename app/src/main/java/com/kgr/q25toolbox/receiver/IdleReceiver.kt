package com.kgr.q25toolbox.receiver

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.Build
import com.kgr.q25toolbox.modules.BtIdleController
import com.kgr.q25toolbox.modules.IdleOff
import com.kgr.q25toolbox.modules.LocationIdleController

/**
 * What starts and stops the timeouts of [IdleOff]. The connection events come through the manifest; the on/off ones only
 * reach a running app ([register]), which this one is through its accessibility service.
 *
 * It has to be exported, because Bluetooth does not run as the system user. Only the system can send these actions.
 */
class IdleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> if (BtIdleController.get(c).enabled) BtIdleController.cancel(c)
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> start(BtIdleController, c)
            BluetoothAdapter.ACTION_STATE_CHANGED -> when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0)) {
                BluetoothAdapter.STATE_ON, BluetoothAdapter.STATE_OFF -> start(BtIdleController, c)
            }
            LocationManager.MODE_CHANGED_ACTION -> start(LocationIdleController, c)
        }
    }

    private fun start(module: IdleOff, c: Context) {
        if (!module.get(c).enabled) return
        val result = goAsync()
        Thread { try { module.start(c) } finally { result.finish() } }.start()
    }

    companion object {
        fun register(c: Context) {
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED).apply { addAction(LocationManager.MODE_CHANGED_ACTION) }
            if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(IdleReceiver(), filter, Context.RECEIVER_EXPORTED)
            else c.registerReceiver(IdleReceiver(), filter)
        }
    }
}
