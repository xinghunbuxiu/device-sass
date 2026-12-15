package com.lixh.device.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Owns Shizuku SDK listener registration so application modules do not depend on SDK types.
 */
class ShizukuEventMonitor {
    private var permissionResultListener: Shizuku.OnRequestPermissionResultListener? = null
    private var binderReceivedListener: Shizuku.OnBinderReceivedListener? = null
    private var binderDeadListener: Shizuku.OnBinderDeadListener? = null

    fun registerPermissionResultListener(listener: (requestCode: Int, granted: Boolean) -> Unit) {
        unregisterPermissionResultListener()
        val adapter = Shizuku.OnRequestPermissionResultListener { requestCode, result ->
            listener(requestCode, result == PackageManager.PERMISSION_GRANTED)
        }
        permissionResultListener = adapter
        Shizuku.addRequestPermissionResultListener(adapter)
    }

    fun unregisterPermissionResultListener() {
        permissionResultListener?.let(Shizuku::removeRequestPermissionResultListener)
        permissionResultListener = null
    }

    fun registerBinderListeners(onReceived: () -> Unit, onDead: () -> Unit) {
        unregisterBinderListeners()
        val receivedAdapter = Shizuku.OnBinderReceivedListener { onReceived() }
        val deadAdapter = Shizuku.OnBinderDeadListener { onDead() }
        binderReceivedListener = receivedAdapter
        binderDeadListener = deadAdapter
        Shizuku.addBinderReceivedListenerSticky(receivedAdapter)
        Shizuku.addBinderDeadListener(deadAdapter)
    }

    fun unregisterBinderListeners() {
        binderReceivedListener?.let(Shizuku::removeBinderReceivedListener)
        binderDeadListener?.let(Shizuku::removeBinderDeadListener)
        binderReceivedListener = null
        binderDeadListener = null
    }
}
