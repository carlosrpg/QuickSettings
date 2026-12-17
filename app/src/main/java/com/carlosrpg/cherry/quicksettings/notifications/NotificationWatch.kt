package com.carlosrpg.cherry.quicksettings.notifications

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.util.Log
import com.carlosrpg.cherry.quicksettings.messages.WhatsApp
import com.carlosrpg.cherry.quicksettings.nav.QsNotificationListener
import com.carlosrpg.cherry.quicksettings.overlay.BootReceiver
import kotlinx.coroutines.delay

/**
 * Keeps the way a notification takes to this app whole, drawer out or not; the overlay service, which is always on,
 * runs it. Each round compares the list with the car's own, so a missed event costs one round and no notification;
 * brings the link to the car back when it is down; and asks WhatsApp Automotive how it is, which starts it when its
 * process is gone (it then tells what it missed itself).
 */
class NotificationWatch(private val context: Context) {
    private val listener = ComponentName(context, QsNotificationListener::class.java)
    private var down = 0

    suspend fun run() {
        while (true) {
            // First, as the system makes the link itself when the app starts.
            delay(ROUND_MS)
            runCatching { link() }.onFailure { Log.w(TAG, "check failed", it) }
            if (WhatsApp.installed(context)) WhatsApp.call(context, "status")
        }
    }

    private fun link() {
        if (QsNotificationListener.instance?.reload() == true) {
            if (down > 0) Log.i(TAG, "notification link back after $down checks")
            down = 0
            return
        }
        if (!context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listener)) return
        down++
        Log.w(TAG, "notification link down, check $down")
        NotificationListenerService.requestRebind(listener)
        // That only helps a link Android let go on purpose. Any change to this app's components makes Android bind its
        // missing listeners: the boot receiver goes between "on" and "on by default", which changes nothing else.
        if (down > 1) context.packageManager.let { pm ->
            val boot = ComponentName(context, BootReceiver::class.java)
            val on = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val next = if (pm.getComponentEnabledSetting(boot) == on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else on
            pm.setComponentEnabledSetting(boot, next, PackageManager.DONT_KILL_APP)
        }
    }

    private companion object {
        const val TAG = "QsNotifications"
        const val ROUND_MS = 30_000L
    }
}
