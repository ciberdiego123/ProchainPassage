package com.prochainpassage.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.edit
import com.prochainpassage.Backend
import com.prochainpassage.MainActivity
import com.prochainpassage.R
import com.prochainpassage.data.Departure
import com.prochainpassage.data.Favourite
import com.prochainpassage.data.catchable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val ACTION_REFRESH = "com.prochainpassage.widget.REFRESH"
private const val ACTION_TICK = "com.prochainpassage.widget.TICK"
private const val JOB_ID = 1
private const val MAX_ROWS = 4
private const val STALE_SECONDS = 15 * 60L
private val clock = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.of("Europe/Paris"))

/**
 * Shows when to leave for each favourite, as clock times: they stay meaningful between refreshes, unlike minutes.
 * PRIM is called hourly (updatePeriodMillis), on tap, and when favourites change. In between, [ACTION_TICK]
 * only moves on to the next departure already in the cache.
 */
class FavouritesWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        render(context)
        fetch(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        render(context)
        val wanted = minOf(Backend.prefs(context).favourites.size, rowsNeeded(context))
        if (WidgetCache(context).rows.size < wanted) fetch(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH -> {
                render(context, updating = true)
                fetch(context)
            }
            ACTION_TICK -> render(context)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        context.getSystemService(AlarmManager::class.java).cancel(broadcast(context, ACTION_TICK))
    }

    companion object {
        fun favouritesChanged(context: Context) {
            if (ids(context).isEmpty()) return
            render(context)
            fetch(context, replace = true)
        }

        fun walkChanged(context: Context) = render(context)

        private fun ids(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FavouritesWidget::class.java))

        private fun rows(manager: AppWidgetManager, id: Int): Int {
            val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            return if (height == 0) 2 else ((height - 40) / 58).coerceIn(1, MAX_ROWS)
        }

        fun rowsNeeded(context: Context): Int {
            val manager = AppWidgetManager.getInstance(context)
            return ids(context).maxOfOrNull { rows(manager, it) } ?: 0
        }

        private fun fetch(context: Context, replace: Boolean = false) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!replace && scheduler.getPendingJob(JOB_ID) != null) return
            fun job() = JobInfo.Builder(JOB_ID, ComponentName(context, WidgetJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            val expedited = Build.VERSION.SDK_INT >= 31 &&
                scheduler.schedule(job().setExpedited(true).build()) == JobScheduler.RESULT_SUCCESS
            if (!expedited) scheduler.schedule(job().build())
        }

        private fun broadcast(context: Context, action: String) = PendingIntent.getBroadcast(
            context, 0, Intent(context, FavouritesWidget::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        fun render(context: Context, updating: Boolean = false) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = ids(context)
            if (ids.isEmpty()) return
            val now = Instant.now()
            val prefs = Backend.prefs(context)
            val cache = WidgetCache(context)
            val favourites = prefs.favourites
            val shown = cache.rows.filter { r -> favourites.any { it.stationId == r.stationId && it.lineId == r.lineId } }
            val updated = cache.updated
            val stale = updated != null && updated.plusSeconds(STALE_SECONDS) <= now

            val rowViews = shown.mapIndexed { i, row ->
                val walk = prefs.walk(row.stationId)
                val next = catchable(row.departures, walk ?: 0, now)
                RemoteViews(context.packageName, R.layout.widget_row).apply {
                    setTextViewText(R.id.badge, row.lineName)
                    setTextColor(R.id.badge, row.textColor)
                    setInt(R.id.badge, "setBackgroundColor", row.color)
                    setTextViewText(R.id.station,
                    if (walk == null) row.station else context.getString(R.string.widget_walk, row.station, walk))
                    val first = next.firstOrNull()
                    if (first == null) {
                        setTextViewText(R.id.detail, context.getString(R.string.widget_tap_refresh))
                        setTextViewText(R.id.leave, "–")
                        setViewVisibility(R.id.leave_label, View.GONE)
                    } else {
                        val later = next.drop(1).take(1).joinToString("") { " · " + clock.format(it.time) }
                        setTextViewText(R.id.detail, "${clock.format(first.time)} ${first.destination}$later")
                        setTextViewText(R.id.leave, clock.format(first.time.minusSeconds((walk ?: 0) * 60L)))
                        setTextViewText(R.id.leave_label, context.getString(
                            if (walk == null) R.string.widget_departs else R.string.widget_leave_by))
                        setViewVisibility(R.id.leave_label, View.VISIBLE)
                    }
                    val open = Intent(context, MainActivity::class.java)
                        .setData(Uri.parse("prochainpassage://board/${row.stationId}/${row.lineId}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    setOnClickPendingIntent(R.id.row, PendingIntent.getActivity(
                        context, i, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                }
            }

            val time = updated?.let { clock.format(it) } ?: "–"
            val status = when {
                favourites.isEmpty() -> context.getString(R.string.widget_empty)
                updating -> context.getString(R.string.widget_updating)
                cache.failed -> context.getString(R.string.widget_failed, time)
                stale -> context.getString(R.string.widget_stale, time)
                else -> context.getString(R.string.updated, time)
            }
            val warn = !updating && favourites.isNotEmpty() && (cache.failed || stale)
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget)
                views.removeAllViews(R.id.rows)
                rowViews.take(rows(manager, id)).forEach { views.addView(R.id.rows, it) }
                views.setTextViewText(R.id.status, (if (Backend.source.isSample) "SAMPLE · " else "") + status)
                views.setTextColor(R.id.status, if (warn) 0xFFFF8A80.toInt() else 0xFFCCD3E0.toInt())
                views.setOnClickPendingIntent(R.id.refresh, broadcast(context, ACTION_REFRESH))
                views.setOnClickPendingIntent(R.id.status, PendingIntent.getActivity(
                    context, 100, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                manager.updateAppWidget(id, views)
            }

            // Next moment something shown becomes wrong. Inexact and non-waking: it costs no battery or API quota.
            val changes = shown.mapNotNull { r ->
                val walk = prefs.walk(r.stationId) ?: 0
                catchable(r.departures, walk, now).firstOrNull()?.time?.minusSeconds(walk * 60L)
            } + listOfNotNull(updated?.plusSeconds(STALE_SECONDS)?.takeIf { it > now })
            changes.minOrNull()?.let {
                context.getSystemService(AlarmManager::class.java)
                    .set(AlarmManager.RTC, it.toEpochMilli() + 1_000, broadcast(context, ACTION_TICK))
            }
        }
    }
}

/** Fetches the favourites the widget has room for, then redraws it. */
class WidgetJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try {
                update()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WidgetCache(this@WidgetJob).failed = true
            }
            FavouritesWidget.render(this@WidgetJob)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return false
    }

    private suspend fun update() {
        val cache = WidgetCache(this)
        val old = cache.rows
        val stations = Backend.stations(this)
        var failed = false
        val rows = Backend.prefs(this).favourites.take(FavouritesWidget.rowsNeeded(this)).mapNotNull { f ->
            val station = stations.find(f.stationId)
            val stop = station?.lines?.find { it.line.id == f.lineId } ?: return@mapNotNull null
            val departures = try {
                Backend.source.departures(stop).filter { it.matches(f) && !it.cancelled }.take(20)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
                old.find { it.stationId == f.stationId && it.lineId == f.lineId }
                    ?.departures?.filter { it.matches(f) }.orEmpty()
            }
            WidgetRow(f.stationId, f.lineId, station.name, stop.line.name,
                stop.line.color.toInt(), stop.line.textColor.toInt(), departures)
        }
        cache.rows = rows
        cache.failed = failed
        if (!failed) cache.updated = Instant.now()
    }

    private fun Departure.matches(f: Favourite) = f.destinations.isEmpty() || destination in f.destinations
}

class WidgetRow(
    val stationId: String, val lineId: String, val station: String,
    val lineName: String, val color: Int, val textColor: Int, val departures: List<Departure>,
)

/** Last fetched data, so the widget can be redrawn without the network. */
class WidgetCache(context: Context) {
    // Separate files so invented sample times can never show up as live ones.
    private val sp = context.getSharedPreferences(
        if (Backend.source.isSample) "widget_sample" else "widget_live", Context.MODE_PRIVATE)

    var failed: Boolean
        get() = sp.getBoolean("failed", false)
        set(value) = sp.edit { putBoolean("failed", value) }

    var updated: Instant?
        get() = sp.getLong("updated", 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)
        set(value) = sp.edit { putLong("updated", value?.toEpochMilli() ?: 0) }

    var rows: List<WidgetRow>
        get() = runCatching {
            val array = JSONArray(sp.getString("rows", null) ?: "[]")
            List(array.length()) { i ->
                val o = array.getJSONObject(i)
                val line = o.getString("line")
                val d = o.getJSONArray("departures")
                WidgetRow(
                    o.getString("stationId"), line, o.getString("station"), o.getString("lineName"),
                    o.getInt("color"), o.getInt("textColor"),
                    List(d.length()) { k ->
                        val e = d.getJSONArray(k)
                        Departure(line, e.getString(1), Instant.ofEpochMilli(e.getLong(0)), realtime = true)
                    },
                )
            }
        }.getOrDefault(emptyList())
        set(value) = sp.edit {
            putString("rows", JSONArray(value.map { r ->
                JSONObject()
                    .put("stationId", r.stationId).put("line", r.lineId).put("station", r.station)
                    .put("lineName", r.lineName).put("color", r.color).put("textColor", r.textColor)
                    .put("departures", JSONArray(r.departures.map {
                        JSONArray().put(it.time.toEpochMilli()).put(it.destination)
                    }))
            }).toString())
        }
}
