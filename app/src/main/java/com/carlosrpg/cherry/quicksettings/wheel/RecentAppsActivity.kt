package com.carlosrpg.cherry.quicksettings.wheel

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.carlosrpg.cherry.quicksettings.R
import com.carlosrpg.cherry.quicksettings.ui.Ltr
import com.carlosrpg.cherry.quicksettings.ui.Qs
import com.carlosrpg.cherry.quicksettings.ui.QsText
import com.carlosrpg.cherry.quicksettings.util.AppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The apps used last, to switch between them: shown when the car's own screen for this could not be opened, with how
 * to make it work.
 * Starting this one again closes it.
 */
class RecentAppsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.getBooleanExtra(EXTRA_CLOSE, false)) return finish()
        setContent { Ltr { Screen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        finish()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    @Composable
    private fun Screen() {
        val apps by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { load() } }
        val shown = apps ?: return
        Box(Modifier.fillMaxSize().background(Color(0x99000000)).clickable { finish() }, contentAlignment = Alignment.Center) {
            Column(
                // Takes the taps between the icons, which would otherwise close the screen.
                Modifier.clip(RoundedCornerShape(Qs.DrawerRadius)).background(Color(0xFF1A2431)).clickable(enabled = false) {}.padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                QsText(stringResource(R.string.recent_apps_title), 24.sp, weight = FontWeight.SemiBold)
                if (shown.isEmpty()) Text(stringResource(R.string.recent_apps_none), Modifier.width(480.dp), color = Qs.TextSoft, fontSize = 18.sp)
                Text(stringResource(R.string.recent_apps_car_hint), Modifier.width(600.dp), color = Qs.TextSoft, fontSize = 18.sp)
                shown.chunked(COLUMNS).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { row.forEach { AppTile(it) } }
                }
            }
        }
    }

    @Composable
    private fun AppTile(pkg: String) {
        Column(
            Modifier.clip(RoundedCornerShape(Qs.TileRadius)).clickable {
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                finish()
            }.width(152.dp).padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AppInfo.largeIcon(this@RecentAppsActivity, pkg)?.let { Image(it.asImageBitmap(), null, Modifier.size(96.dp)) }
            QsText(AppInfo.label(this@RecentAppsActivity, pkg) ?: pkg, 18.sp)
        }
    }

    private fun load(): List<String> {
        val now = System.currentTimeMillis()
        val opened = ArrayList<String>()
        // Without usage access the system answers with no events.
        val events = getSystemService(UsageStatsManager::class.java).queryEvents(now - LOOKBACK_MS, now)
        val event = UsageEvents.Event()
        while (events?.getNextEvent(event) == true) {
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) opened += event.packageName
        }
        val home = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }
        // The star button itself brings the car's settings up, so they would always come first.
        val hidden = home + packageName + WheelButtonsController.STOCK_SETTINGS
        return recentApps(opened, MAX_APPS) { it !in hidden && packageManager.getLaunchIntentForPackage(it) != null }
            .onEach { AppInfo.label(this, it); AppInfo.largeIcon(this, it) } // read here, off the main thread
    }

    companion object {
        private const val EXTRA_CLOSE = "close"
        private const val COLUMNS = 4
        private const val MAX_APPS = 12
        private const val LOOKBACK_MS = 24 * 60 * 60 * 1000L

        /** Opens the screen, or closes it when it is the one in [front] ("package/class"). */
        fun toggle(context: Context, front: String?) {
            val close = front == "${context.packageName}/${RecentAppsActivity::class.java.name}"
            context.startActivity(
                Intent(context, RecentAppsActivity::class.java).putExtra(EXTRA_CLOSE, close).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
