package com.lixh.device

import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import com.lixh.device.core.DeviceInfoProvider

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val snapshot = DeviceInfoProvider.read(this)
        val status = """
            Lixh Device
            ${snapshot.manufacturer} ${snapshot.model}
            Android ${snapshot.androidRelease} (API ${snapshot.apiLevel})
            Device core initialized
        """.trimIndent()

        setContentView(
            TextView(this).apply {
                text = status
                textSize = 18f
                setPadding(32, 48, 32, 32)
            }
        )
    }
}
