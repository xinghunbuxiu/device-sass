package com.lixh.device.core

import android.os.Build

object DeviceInfoProvider {
    fun read(): DeviceSnapshot = DeviceSnapshot(
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        apiLevel = Build.VERSION.SDK_INT
    )
}
