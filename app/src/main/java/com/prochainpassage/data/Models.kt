package com.prochainpassage.data

import java.text.Normalizer
import java.time.Duration
import java.time.Instant
import kotlin.math.ceil

enum class Mode {
    METRO, RER, TRANSILIEN, TRAM, TER, SHUTTLE, CABLE, FUNICULAR, BUS;

    /** Station screens for trains show clock time, train code and platform; the others show minutes. */
    val isTrain get() = this == RER || this == TRANSILIEN || this == TER
}

data class Line(val id: String, val name: String, val mode: Mode, val color: Long, val textColor: Long)

/** [areas] are the stop-area ids (ZdA) to query for this line at this station. */
data class StationLine(val line: Line, val areas: List<String>)

data class Station(
    val id: String,
    val name: String,
    val town: String,
    val lat: Double,
    val lon: Double,
    val lines: List<StationLine>,
) {
    val nameKey = normalize(name)
    val searchKey = nameKey + " " + normalize(town)
}

data class Departure(
    val lineId: String,
    val destination: String,
    val time: Instant,
    /** False when only the timetable time is known. */
    val realtime: Boolean,
    val aimed: Instant? = null,
    val atStop: Boolean = false,
    val cancelled: Boolean = false,
    val platform: String? = null,
    val trainCode: String? = null,
) {
    /** Whole minutes left, rounded down so we never promise more time than there is. */
    fun minutes(now: Instant): Long = Duration.between(now, time).toMinutes().coerceAtLeast(0)

    fun delayMinutes(): Long =
        if (aimed == null) 0 else Duration.between(aimed, time).toMinutes().coerceAtLeast(0)
}

/** Minutes before you must leave, or null if this departure can't be caught on foot. */
fun leaveIn(departure: Departure, walkMinutes: Int, now: Instant): Long? {
    val seconds = Duration.between(now, departure.time).seconds - walkMinutes * 60L
    return if (seconds < 0 || departure.cancelled) null else seconds / 60
}

/**
 * Rough walking time for a straight-line distance: streets add about 30 %, at 80 m a minute (4.8 km/h).
 * Rounded up, so it errs towards leaving early.
 */
fun walkEstimate(metres: Int): Int = ceil(metres * 1.3 / 80).toInt()

/** Always added to the estimated walk. */
const val WALK_MARGIN = 2

/** Departures that can still be caught on foot, soonest first. */
fun catchable(departures: List<Departure>, walkMinutes: Int, now: Instant): List<Departure> =
    departures.filter { leaveIn(it, walkMinutes, now) != null }.sortedBy { it.time }

data class Favourite(val stationId: String, val lineId: String, val destinations: Set<String>)

private val accents = Regex("\\p{Mn}+")
private val separators = Regex("[^a-z0-9]+")

fun normalize(s: String): String =
    Normalizer.normalize(s.lowercase().replace("œ", "oe"), Normalizer.Form.NFD)
        .replace(accents, "").replace(separators, " ").trim()
