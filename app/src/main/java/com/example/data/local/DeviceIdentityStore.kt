package com.example.data.local

import android.content.Context
import android.os.Build
import java.util.UUID

class DeviceIdentityStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("scholarink_device_id", Context.MODE_PRIVATE)

    val deviceId: String by lazy {
        prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { generated ->
            prefs.edit().putString("device_id", generated).apply()
        }
    }

    val deviceName: String
        get() {
            val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
            val model = Build.MODEL?.trim().orEmpty()
            return if (model.startsWith(manufacturer, ignoreCase = true)) {
                model.ifBlank { "Android Device" }
            } else {
                "$manufacturer $model".trim().ifBlank { "Android Device" }
            }.take(100)
        }
}
