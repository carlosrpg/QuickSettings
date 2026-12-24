package com.carlosrpg.cherry.quicksettings.settings

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.os.Process
import com.carlosrpg.cherry.quicksettings.automation.AutomationStore
import com.carlosrpg.cherry.quicksettings.nav.QsNotificationListener

/** The permissions the car can only be given over adb. The setup page (docs/setup.js) grants them all with one button. */
object Grants {
    fun notifications(context: Context): Boolean = context.getSystemService(NotificationManager::class.java)
        .isNotificationListenerAccessGranted(ComponentName(context, QsNotificationListener::class.java))

    fun usage(context: Context): Boolean = context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
    ) == AppOpsManager.MODE_ALLOWED

    /**
     * Whether any is missing. Drawing over apps is not asked about: without it there is no drawer to say so in. Nor is
     * the tap pass-through: the app switches it on by itself once it may enable its own services.
     */
    fun missing(context: Context, topBar: Boolean): Boolean =
        !notifications(context) || !AutomationStore.canEnableItself(context) || (topBar && !usage(context))
}
