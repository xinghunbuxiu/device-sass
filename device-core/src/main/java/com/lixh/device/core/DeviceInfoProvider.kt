package com.lixh.device.core

import android.content.Context
import android.os.Build

object DeviceInfoProvider {
    fun read(context: Context): DeviceSnapshot {
        context.applicationContext
        return DeviceSnapshot(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            apiLevel = Build.VERSION.SDK_INT
        )
    }
}
