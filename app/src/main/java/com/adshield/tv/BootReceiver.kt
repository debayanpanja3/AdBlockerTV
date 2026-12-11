package com.adshield.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!Prefs.bootStart(context)) return
        if (VpnService.prepare(context) != null) return // permission not granted yet
        try {
            context.startService(Intent(context, AdBlockService::class.java))
        } catch (_: Exception) {
        }
    }
}
