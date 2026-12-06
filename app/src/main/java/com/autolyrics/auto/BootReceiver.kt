package com.autolyrics.auto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.autolyrics.media.MediaTracker

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            try {
                MediaTracker.getInstance(context).refreshActiveSession()
            } catch (_: Exception) { }
        }
    }
}
