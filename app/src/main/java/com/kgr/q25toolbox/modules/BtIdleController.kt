package com.kgr.q25toolbox.modules

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.kgr.q25toolbox.core.RootShell
import com.kgr.q25toolbox.core.SystemSettings

/**
 * Switches Bluetooth off when nothing has been connected for a while: an idle radio holds hal_bluetooth_lock and keeps
 * the phone from deep sleep. The timeout begins when Bluetooth is switched on or a device disconnects, and a new
 * connection drops it (see IdleReceiver). Watching takes the "nearby devices" permission; switching off takes the shell,
 * because Android no longer lets apps do it.
 */
object BtIdleController : IdleOff("bt", "bt_idle.sh", 3) {

    override fun granted(c: Context) =
        Build.VERSION.SDK_INT < 31 || SystemSettings.holds(Manifest.permission.BLUETOOTH_CONNECT)

    override fun grant(c: Context) {
        if (Build.VERSION.SDK_INT >= 31) SystemSettings.grant(Manifest.permission.BLUETOOTH_CONNECT)
    }

    // The setting rather than the adapter, which is still starting when the app comes up after a reboot.
    override fun isOn(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BLUETOOTH_ON, 0) != 0

    private fun adapter(c: Context): BluetoothAdapter? = c.getSystemService(BluetoothManager::class.java)?.adapter

    /** Whether any device is connected; null when that cannot be known. */
    @SuppressLint("MissingPermission") // checked by granted()
    fun connected(c: Context): Boolean? {
        if (!granted(c)) return null
        return try {
            val adapter = adapter(c) ?: return null
            // Low energy devices need not be paired; everything else that connects is.
            c.getSystemService(BluetoothManager::class.java).getConnectedDevices(BluetoothProfile.GATT).isNotEmpty() ||
                adapter.bondedDevices.any(::isConnected)
        } catch (e: Exception) {
            Log.w("Q25Toolbox", "idleOff bt: cannot read the connections", e)
            null
        }
    }

    // Hidden, but open to apps: the only call that covers every kind of connection.
    private fun isConnected(d: BluetoothDevice) = BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean

    // In use, or not known: leave it alone. The next disconnection starts over.
    override fun waitMore(c: Context, timeoutMs: Long): Long? = if (connected(c) == false) 0 else null

    override fun switchOff(c: Context): Boolean {
        val adapter = adapter(c) ?: return false
        for (cmd in listOf("cmd bluetooth_manager disable", "svc bluetooth disable")) {
            RootShell.run(cmd)
            repeat(8) {
                if (!adapter.isEnabled) return true
                Thread.sleep(500)
            }
        }
        return false
    }
}
