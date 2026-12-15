package com.lixh.device.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

internal interface ShizukuAccess {
    fun isBinderAlive(): Boolean
    fun isApiSupported(): Boolean
    fun hasPermission(): Boolean
    fun requestPermission(requestCode: Int)
}

internal object PlatformShizukuAccess : ShizukuAccess {
    override fun isBinderAlive(): Boolean = Shizuku.pingBinder()

    override fun isApiSupported(): Boolean = !Shizuku.isPreV11()

    override fun hasPermission(): Boolean =
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED

    override fun requestPermission(requestCode: Int) {
        Shizuku.requestPermission(requestCode)
    }
}
