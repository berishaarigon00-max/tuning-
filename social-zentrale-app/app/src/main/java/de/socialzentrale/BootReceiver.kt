package de.socialzentrale

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Nach Neustart des Handys oder App-Update automatisch weiterlaufen. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        try {
            ZentraleService.start(ctx)
        } catch (e: Exception) {
            Log.w("Zentrale", "Start nach Neustart nicht erlaubt", e)
            ZentraleService.scheduleTick(ctx)
        }
    }
}
