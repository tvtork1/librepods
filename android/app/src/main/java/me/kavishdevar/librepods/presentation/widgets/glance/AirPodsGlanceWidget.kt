/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

@file:OptIn(ExperimentalMaterial3Api::class)

package me.kavishdevar.librepods.presentation.widgets.glance

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kavishdevar.librepods.MainActivity
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.bluetooth.AACPManager
import me.kavishdevar.librepods.services.ServiceManager
import java.util.Date

class AirPodsGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AirPodsGlanceWidget()
}

class AirPodsGlanceWidget : GlanceAppWidget() {

    companion object {
        private val BATTERY_ONLY = DpSize(110.dp, 40.dp)
        private val BATTERY_WIDE = DpSize(200.dp, 40.dp)
        private val WITH_MODES = DpSize(200.dp, 100.dp)
    }

    override val sizeMode = SizeMode.Responsive(setOf(BATTERY_ONLY, BATTERY_WIDE, WITH_MODES))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initial = AirPodsWidgetState.current(context)
        val flow = AirPodsWidgetState.flow(context)
        provideContent {
            val data by flow.collectAsState()
            GlanceTheme {
                WidgetContent(data ?: initial)
            }
        }
    }
}

private val MODES = listOf(
    2 to (R.string.glance_widget_mode_anc to R.drawable.noise_cancellation),
    3 to (R.string.glance_widget_mode_transparency to R.drawable.transparency),
    4 to (R.string.glance_widget_mode_adaptive to R.drawable.adaptive),
    1 to (R.string.glance_widget_mode_off to R.drawable.ic_widget_mode_off),
)

@Composable
private fun WidgetContent(data: AirPodsWidgetData) {
    val size = LocalSize.current
    val showModes = size.height >= 100.dp
    val compact = size.width < 160.dp
    val live = data.connected

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .appWidgetBackground()
            .cornerRadius(24.dp)
            .background(GlanceTheme.colors.widgetBackground)
            .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().clickable(actionStartActivity<MainActivity>()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BatteryCell(R.drawable.airpods_pro_left_notification, "L", data.left, live && !data.left.stale, compact)
            BatteryCell(R.drawable.airpods_pro_right_notification, "R", data.right, live && !data.right.stale, compact)
            BatteryCell(R.drawable.airpods_pro_case_notification, null, data.case, live && !data.case.stale, compact)
        }
        if (!live) {
            Text(
                text = statusText(LocalContext.current, data.updatedAt),
                maxLines = 1,
                style = TextStyle(color = GlanceTheme.colors.outline, fontSize = 10.sp),
                modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
            )
        }
        if (showModes) {
            Spacer(GlanceModifier.height(8.dp))
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                MODES.forEachIndexed { index, (mode, res) ->
                    if (index > 0) Spacer(GlanceModifier.width(4.dp))
                    ModeButton(mode, res.first, res.second, data.ancMode == mode, live)
                }
            }
        }
    }
}

@Composable
private fun androidx.glance.layout.RowScope.BatteryCell(
    iconRes: Int,
    label: String?,
    battery: PodBattery,
    live: Boolean,
    compact: Boolean,
) {
    val main: ColorProvider = if (live) GlanceTheme.colors.onSurface else GlanceTheme.colors.outline
    val accent: ColorProvider = if (live) GlanceTheme.colors.primary else GlanceTheme.colors.outline
    Row(
        modifier = GlanceModifier.defaultWeight(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!compact || label == null) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = label ?: "Case",
                colorFilter = ColorFilter.tint(accent),
                modifier = GlanceModifier.size(width = 12.dp, height = 18.dp),
            )
            Spacer(GlanceModifier.width(2.dp))
        }
        if (label != null && compact) {
            Text(label, style = TextStyle(color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold))
            Spacer(GlanceModifier.width(2.dp))
        }
        Text(
            text = if (battery.level in 0..100) "${battery.level}%" else "—",
            maxLines = 1,
            style = TextStyle(
                color = main,
                fontSize = if (compact) 13.sp else 16.sp,
                fontWeight = FontWeight.Medium,
            ),
        )
        if (battery.charging && live) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_bolt),
                contentDescription = "Charging",
                colorFilter = ColorFilter.tint(accent),
                modifier = GlanceModifier.size(12.dp),
            )
        }
    }
}

@Composable
private fun androidx.glance.layout.RowScope.ModeButton(
    mode: Int,
    labelRes: Int,
    iconRes: Int,
    active: Boolean,
    live: Boolean,
) {
    val context = LocalContext.current
    val bg: ColorProvider
    val fg: ColorProvider
    when {
        active && live -> { bg = GlanceTheme.colors.primary; fg = GlanceTheme.colors.onPrimary }
        active -> { bg = GlanceTheme.colors.surfaceVariant; fg = GlanceTheme.colors.onSurfaceVariant }
        live -> { bg = GlanceTheme.colors.secondaryContainer; fg = GlanceTheme.colors.onSecondaryContainer }
        else -> { bg = GlanceTheme.colors.widgetBackground; fg = GlanceTheme.colors.outline }
    }
    var modifier = GlanceModifier
        .defaultWeight()
        .height(48.dp)
        .cornerRadius(16.dp)
        .background(bg)
    if (live) {
        modifier = modifier.clickable(
            actionRunCallback<SetListeningModeAction>(actionParametersOf(SetListeningModeAction.MODE to mode))
        )
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = context.getString(labelRes),
                colorFilter = ColorFilter.tint(fg),
                modifier = GlanceModifier.size(18.dp),
            )
            Text(
                text = context.getString(labelRes),
                maxLines = 1,
                style = TextStyle(color = fg, fontSize = 10.sp),
            )
        }
    }
}

private fun statusText(context: Context, updatedAt: Long): String {
    if (updatedAt <= 0L) return context.getString(R.string.glance_widget_not_connected)
    val time = DateFormat.getTimeFormat(context).format(Date(updatedAt))
    val stamp = if (DateUtils.isToday(updatedAt)) time else {
        DateUtils.formatDateTime(
            context, updatedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        ) + ", " + time
    }
    return context.getString(R.string.glance_widget_updated_at, stamp)
}

class SetListeningModeAction : ActionCallback {
    companion object {
        val MODE = ActionParameters.Key<Int>("listening_mode")
    }

    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val mode = parameters[MODE] ?: return
        val service = ServiceManager.getService()
        if (service == null) {
            Log.w("AirPodsGlanceWidget", "Service unavailable, cannot set listening mode")
            return
        }
        // Same path as the existing widget / QS tile; the AirPods echo the new mode back,
        // which updates the widget through AirPodsWidgetState.
        withContext(Dispatchers.IO) {
            runCatching {
                service.aacpManager.sendControlCommand(
                    AACPManager.Companion.ControlCommandIdentifiers.LISTENING_MODE.value,
                    mode
                )
            }.onFailure { Log.e("AirPodsGlanceWidget", "Failed to set listening mode: $it") }
        }
    }
}
