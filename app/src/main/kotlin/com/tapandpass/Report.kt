package com.tapandpass

import android.content.Context
import android.os.Build

/** What is needed to look into a problem: the phone, the app and what failed. Never names or files. */
object Report {
    fun build(context: Context, state: AppState): String {
        val app = context.packageManager.getPackageInfo(context.packageName, 0)
        return """
            Tap and Pass ${app.versionName} (${app.longVersionCode})
            Phone: ${Build.MANUFACTURER} ${Build.MODEL}
            Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})
            Problem: ${state.problem ?: "none recorded"}
            Missing: ${Requirements.missing(context) ?: "nothing"}
            Wi-Fi Direct allowed: ${Requirements.canUseWifiDirect(context)}
            Bluetooth only: ${state.bluetoothOnly}
            Other phone (model and Android version):
        """.trimIndent()
    }
}
