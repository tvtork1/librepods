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

package me.kavishdevar.librepods.presentation.widgets.glance

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.kavishdevar.librepods.data.AirPodsNotifications
import me.kavishdevar.librepods.data.Battery
import me.kavishdevar.librepods.data.BatteryComponent
import me.kavishdevar.librepods.data.BatteryStatus

data class PodBattery(
    val level: Int = -1,
    val charging: Boolean = false,
    /** True when [level] is the last known value because this part is not reporting now. */
    val stale: Boolean = false,
)

data class AirPodsWidgetData(
    val left: PodBattery = PodBattery(),
    val right: PodBattery = PodBattery(),
    val case: PodBattery = PodBattery(),
    /** Listening mode as used by AACP: 1 = off, 2 = ANC, 3 = transparency, 4 = adaptive, 0 = unknown. */
    val ancMode: Int = 0,
    val connected: Boolean = false,
    val updatedAt: Long = 0L,
)

/**
 * Last known AirPods state for the home screen widget.
 *
 * AirPodsService pushes every battery / listening mode change here; the state is persisted so the
 * widget can show the last known values (greyed out) after a disconnect or process restart, and the
 * widget is redrawn immediately on every change, without periodic polling.
 */
object AirPodsWidgetState {
    private const val TAG = "AirPodsWidgetState"
    private const val PREFS = "glance_widget_state"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val state = MutableStateFlow<AirPodsWidgetData?>(null)
    private var receiver: BroadcastReceiver? = null

    fun current(context: Context): AirPodsWidgetData {
        state.value?.let { return it }
        synchronized(this) {
            state.value?.let { return it }
            // A fresh process never starts "connected": the service reports that itself.
            val loaded = load(context.applicationContext).copy(connected = false)
            state.value = loaded
            return loaded
        }
    }

    fun flow(context: Context): StateFlow<AirPodsWidgetData?> {
        current(context)
        return state
    }

    fun onBattery(context: Context, batteries: List<Battery>) = mutate(context) { old ->
        old.copy(
            left = merge(old.left, batteries.find { it.component == BatteryComponent.LEFT }),
            right = merge(old.right, batteries.find { it.component == BatteryComponent.RIGHT }),
            case = merge(old.case, batteries.find { it.component == BatteryComponent.CASE }),
            connected = true,
        )
    }

    fun onListeningMode(context: Context, mode: Int) {
        if (mode !in 1..4) return
        mutate(context) { it.copy(ancMode = mode, connected = true) }
    }

    fun onDisconnected(context: Context) = mutate(context) { it.copy(connected = false) }

    /** Called from AirPodsService.onCreate: listens to the service's own disconnect broadcasts. */
    fun attach(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            if (receiver != null) return
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    if (intent.action == AirPodsNotifications.AIRPODS_DISCONNECTED) onDisconnected(c)
                }
            }
            ContextCompat.registerReceiver(
                app, r, IntentFilter(AirPodsNotifications.AIRPODS_DISCONNECTED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiver = r
        }
    }

    fun detach(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            receiver?.let { runCatching { app.unregisterReceiver(it) } }
            receiver = null
        }
        onDisconnected(app)
    }

    private fun merge(previous: PodBattery, battery: Battery?): PodBattery {
        // A pod that is out of range reports DISCONNECTED: keep its last known level.
        if (battery == null || battery.status == BatteryStatus.DISCONNECTED || battery.level !in 0..100) {
            return previous.copy(charging = false, stale = true)
        }
        return PodBattery(
            level = battery.level,
            charging = battery.status == BatteryStatus.CHARGING ||
                battery.status == BatteryStatus.OPTIMIZED_CHARGING,
        )
    }

    private fun mutate(context: Context, transform: (AirPodsWidgetData) -> AirPodsWidgetData) {
        val app = context.applicationContext
        val changed: Boolean
        val next: AirPodsWidgetData
        synchronized(this) {
            val old = current(app)
            val candidate = transform(old)
            changed = candidate.copy(updatedAt = 0) != old.copy(updatedAt = 0)
            next = if (candidate.connected) candidate.copy(updatedAt = System.currentTimeMillis())
            else candidate
            state.value = next
        }
        save(app, next)
        if (changed) {
            scope.launch {
                try {
                    AirPodsGlanceWidget().updateAll(app)
                } catch (e: Exception) {
                    Log.w(TAG, "Widget update failed: $e")
                }
            }
        }
    }

    private fun load(context: Context): AirPodsWidgetData {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return AirPodsWidgetData(
            left = PodBattery(p.getInt("left_level", -1), p.getBoolean("left_charging", false)),
            right = PodBattery(p.getInt("right_level", -1), p.getBoolean("right_charging", false)),
            case = PodBattery(p.getInt("case_level", -1), p.getBoolean("case_charging", false)),
            ancMode = p.getInt("anc_mode", 0),
            connected = p.getBoolean("connected", false),
            updatedAt = p.getLong("updated_at", 0L),
        )
    }

    private fun save(context: Context, d: AirPodsWidgetData) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("left_level", d.left.level).putBoolean("left_charging", d.left.charging)
            .putInt("right_level", d.right.level).putBoolean("right_charging", d.right.charging)
            .putInt("case_level", d.case.level).putBoolean("case_charging", d.case.charging)
            .putInt("anc_mode", d.ancMode)
            .putBoolean("connected", d.connected)
            .putLong("updated_at", d.updatedAt)
            .apply()
    }
}
