package com.carlosrpg.cherry.quicksettings.ui

import android.content.Context
import android.view.View
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.jconfig.carbus.carinfo.CabinTempSpec

/**
 * Left to right whatever the system says: right-hand-drive J7s run the head unit right to left,
 * which would mirror every card. Only the open drawer's sliders follow the driver's side.
 */
@Composable
fun Ltr(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** The driver sits on the right: right-hand-drive J7s run the head unit right to left. */
fun driverOnRight(context: Context): Boolean =
    context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL

/** Night Glass tokens from the approved styleguide. */
object Qs {
    // Android 11 has no window blur, so the "glass" is denser than the styleguide's 56%
    // to keep tiles legible over busy apps.
    val Glass = Color(0xD90E121A)       // #0E121A at 85%
    val GlassOpen = Color(0xE60E121A)   // 90% when fully open
    val Tile = Color(0x0FFFFFFF)        // white 6%
    val Hairline = Color(0x1AFFFFFF)    // white 10%
    val Button = Color(0x12FFFFFF)
    val Text = Color(0xFFEEF2F7)
    val TextSoft = Color(0xFFC6D0DC)
    val Muted = Color(0xFF9AA6B6)
    val Dim = Color(0xFF6B7686)

    val Cool = Color(0xFF2F6BFF)
    val Mid = Color(0xFF8A7BBF)
    val Warm = Color(0xFFFF7A2E)
    val Energy = Color(0xFF3DDC97)
    val EnergyLow = Color(0xFFFFB547)
    val EnergyCritical = Color(0xFFFF5A5F)
    val Fuel = Color(0xFFF2B84B)
    val Route = Color(0xFF4DA3FF)
    val Mode = Color(0xFF3DDC97)

    val DrawerRadius = 32.dp
    val TileRadius = 22.dp
    val ButtonRadius = 16.dp
    val TileSize = 96.dp
    val TouchMin = 56.dp

    val Label = 12.sp
    val Body = 15.sp

    fun chargeColor(soc: Int?): Color = when {
        soc == null -> Muted
        soc < 15 -> EnergyCritical
        soc < 30 -> EnergyLow
        else -> Energy
    }

    /**
     * A set temperature's colour on the car's 16..30 °C range, read against the outside one ([outsideC], 25 °C when
     * the car gives none, held within the range): the scale's middle at the outside temperature, blue at the lowest
     * setting and orange at the highest, so each setting has a colour of its own.
     */
    fun tempColor(celsius: Int?, outsideC: Int?): Color {
        val outside = (outsideC ?: 25).coerceIn(CabinTempSpec.MIN, CabinTempSpec.MAX)
        val c = (celsius ?: outside).coerceIn(CabinTempSpec.MIN, CabinTempSpec.MAX)
        return when {
            c < outside -> lerp(Cool, Mid, (c - CabinTempSpec.MIN) / (outside - CabinTempSpec.MIN).toFloat())
            c > outside -> lerp(Mid, Warm, (c - outside) / (CabinTempSpec.MAX - outside).toFloat())
            else -> Mid
        }
    }

    val TempGradient = Brush.verticalGradient(listOf(Warm, Mid, Cool))
}

/** Icons drawn from 24×24 SVG path data, in the styleguide's 2 px round stroke. */
object Icons {
    const val Play = "M8 5v14l11-7z"
    const val Pause = "M7 5h4v14H7zM13 5h4v14h-4z"
    const val Prev = "M6 5h2v14H6zM19 5v14L9 12z"
    const val Next = "M16 5h2v14h-2zM5 5v14l10-7z"
    const val Volume = "M4 9h4l5-4v14l-5-4H4zM16 9a4 4 0 0 1 0 6M18.5 6.5a7.5 7.5 0 0 1 0 11"
    const val Mute = "M4 9h4l5-4v14l-5-4H4zM16 9l5 6M21 9l-5 6"
    const val Mic = "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3"
    const val MicOff = "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3M3 3l18 18"
    const val Plus = "M12 5v14M5 12h14"
    const val Minus = "M5 12h14"
    const val ChevronLeft = "M15 6l-6 6 6 6"
    const val ChevronRight = "M9 6l6 6-6 6"
    const val DoubleRight = "M6 6l6 6-6 6M12 6l6 6-6 6"
    const val DoubleLeft = "M12 6l-6 6 6 6M18 6l-6 6 6 6"
    const val Close = "M6 6l12 12M18 6L6 18"
    const val Tune = "M4 7h9M17 7h3M4 17h3M11 17h9M17 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M11 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0"
    const val OpenApp = "M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5"
    const val TurnRight = "M7 20v-6a4 4 0 0 1 4-4h7M14 6l4 4-4 4"
    /** A speaking head: the navigation voice. */
    const val Voice = "M4 21v-3.6A7 7 0 1 1 15 10l1.5 3h-2v2.5a2 2 0 0 1-2 2H10V21M18.5 7.5a4 4 0 0 1 0 5M21 5a7.5 7.5 0 0 1 0 10"
    const val NavArrow = "M12 2l7 19-7-4-7 4z"
    const val Pin = "M12 21s-7-6.5-7-11a7 7 0 0 1 14 0c0 4.5-7 11-7 11zM14.5 10a2.5 2.5 0 1 1-5 0a2.5 2.5 0 1 1 5 0"
    const val Battery = "M4 7h12a2 2 0 0 1 2 2v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2zM21 10v4"
    const val BatteryBolt = "$Battery M11 9l-2 3h3l-2 3"
    const val BatteryLock = "$Battery M7 12h6"
    /** An upright battery, empty: Forced battery mode, its hold target written inside. */
    const val BatteryUpright = "M10 2.5h4M8.5 4.5h7a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2h-7a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2z"
    const val Fuel = "M4 21V5a2 2 0 0 1 2-2h6a2 2 0 0 1 2 2v16M3 21h12M14 9h2a2 2 0 0 1 2 2v5a1.5 1.5 0 0 0 3 0V8l-3-3M7 8h4"
    const val Wind = "M3 8h10a3 3 0 1 0-3-3M3 12h15a3 3 0 1 1-3 3M3 16h7"
    const val Thermometer = "M14 14.76V3.5a2 2 0 0 0-4 0v11.26a4 4 0 1 0 4 0zM12 10v5.5"
    /** Air-conditioner unit blowing air: the climate mark behind the quadrant (after SVG Repo's CC0 "airconditioning-o"). */
    const val AirConditioner = "M5 3h14a3 3 0 0 1 3 3v3a3 3 0 0 1-3 3H5a3 3 0 0 1-3-3V6a3 3 0 0 1 3-3zM5.5 8.5h13M12 14v7M8 14c0 3-1.3 5.3-3.6 7M16 14c0 3 1.3 5.3 3.6 7"
    const val Bulb = "M9 18h6M10 21h4M12 3a6 6 0 0 0-3.6 10.8c.7.6 1.1 1.4 1.1 2.2h5c0-.8.4-1.6 1.1-2.2A6 6 0 0 0 12 3"
    const val MarkerBolt = "M12 21.5s-6.5-6-6.5-11.2a6.5 6.5 0 1 1 13 0c0 5.2-6.5 11.2-6.5 11.2M12.9 6.6l-2.4 3.6h3l-2.4 3.6"
    const val Cluster = "M3.5 17a8.5 8.5 0 0 1 17 0M12 17l3.6-5.6M2.5 20h19"
    /** A clock with a turn-back arrow: recently played. */
    const val History = "M3 12a9 9 0 1 0 2.64-6.36L3 8.3M3 3.5v4.8h4.8M12 7.5V12l3 2"
    const val Wifi ="M5 12.6a10 10 0 0 1 14 0M8.5 16.1a5 5 0 0 1 7 0M2 9a15 15 0 0 1 20 0M12 19.5h.01"
    const val WifiOff = "M5 12.6a10 10 0 0 1 14 0M8.5 16.1a5 5 0 0 1 7 0M2 9a15 15 0 0 1 20 0M12 19.5h.01M3 3l18 18"
    const val Terminal = "M4 6h16v12H4zM7.5 10l2.5 2l-2.5 2M12.5 14.5h4"
    const val Power = "M12 4v8M7.6 6.6a7 7 0 1 0 8.8 0"
    const val SyncZones = "M4 9h13l-3.5-3.5M20 15H7l3.5 3.5"
    const val Stop = "M7 7h10v10H7z"
    /** A push pin: a trip kept past the retention period. */
    const val Pushpin = "M9 3h6M10 3v6l-3 5h10l-3-5V3M12 14v7"
    const val Refresh = "M20 12a8 8 0 1 1-2.34-5.66M20 4v4.5h-4.5"
    const val Recirculate = "M18.5 9A7 7 0 1 0 19 13.5M19 4.5V9h-4.5"
    const val Collision = "M12 4L21 19H3ZM12 10v4M12 16.5h.01"
    const val Brake = "M17 12a5 5 0 1 1-10 0a5 5 0 1 1 10 0M5 7a8 8 0 0 0 0 10M19 7a8 8 0 0 1 0 10M12 10v2M12 14h.01"
    const val AutoHold = "M19 12a7 7 0 1 1-14 0a7 7 0 1 1 14 0M9.5 15l2.5-6 2.5 6M10.3 13h3.4"
    const val Lane = "M7 20L10 4M17 20L14 4M12 13v3"
    const val Drag = "M9 6h.01M15 6h.01M9 12h.01M15 12h.01M9 18h.01M15 18h.01"
    const val Phone = "M8 3h8a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zM11 18h2"
    const val Download = "M12 4v11M7.5 10.5L12 15l4.5-4.5M5 20h14"
    /** A winding route between two ends. */
    const val Trip = "M6 19a2 2 0 1 1-4 0a2 2 0 1 1 4 0M22 5a2 2 0 1 1-4 0a2 2 0 1 1 4 0M6 19h9a3.5 3.5 0 0 0 0-7H9a3.5 3.5 0 0 1 0-7h9"
    const val Check = "M5 12.5l5 5L19 7"
    const val Send = "M4 12L20 4l-5 16-4-6zM11 14L20 4"
    const val Chat = "M5 5h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-7l-4 3v-3H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z"
    const val Bell = "M6 10a6 6 0 0 1 12 0c0 5 2 6.5 2 6.5H4S6 15 6 10zM10 20a2.2 2.2 0 0 0 4 0"
    const val Trash = "M4 7h16M9.5 7V4.5h5V7M6.5 7l.8 12.5h9.4L17.5 7M10.2 11v5M13.8 11v5"
    const val ChevronUp = "M6 15l6-6 6 6"
    const val ChevronDown = "M6 9l6 6 6-6"
    const val Sun = "M16 12a4 4 0 1 1-8 0a4 4 0 1 1 8 0M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"
}

@Composable
fun QsIcon(
    path: String,
    tint: Color,
    size: Dp = 24.dp,
    filled: Boolean = false,
    strokeWidth: Float = 2f,
    modifier: Modifier = Modifier,
    viewport: Float = 24f,
) {
    val parsed = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / viewport
        scale(k, k, pivot = Offset.Zero) {
            drawPath(
                parsed, tint,
                style = if (filled) Fill else Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}
