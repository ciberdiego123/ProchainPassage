package com.prochainpassage.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

interface DepartureSource {
    /** True when the departures are invented, so the UI must say so. */
    val isSample: Boolean
    suspend fun departures(stop: StationLine): List<Departure>
}

class PrimException(val code: Int) : IOException("PRIM HTTP $code")

/** Real-time departures from Île-de-France Mobilités (SIRI Lite stop-monitoring). */
class PrimSource(private val baseUrl: String, private val apiKey: String) : DepartureSource {
    override val isSample = false

    /** Lines at the same station share a stop area, so switching between them costs no extra request. */
    private val cache = ConcurrentHashMap<String, Pair<Instant, List<Departure>>>()

    override suspend fun departures(stop: StationLine): List<Departure> = coroutineScope {
        stop.areas.map { area -> async(Dispatchers.IO) { load(area) } }
            .awaitAll()
            .flatten()
            .filter { it.lineId == stop.line.id }
            .sortedBy { it.time }
    }

    private fun load(area: String): List<Departure> {
        cache[area]?.let { (at, found) -> if (at > Instant.now().minusSeconds(30)) return found }
        return parseStopMonitoring(fetch(area)).also { cache[area] = Instant.now() to it }
    }

    private fun fetch(area: String): String {
        val ref = URLEncoder.encode("STIF:StopArea:SP:$area:", "UTF-8")
        val c = URL("$baseUrl/stop-monitoring?MonitoringRef=$ref").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/json")
            if (apiKey.isNotEmpty()) c.setRequestProperty("apikey", apiKey)
            if (c.responseCode != 200) throw PrimException(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** Lenient on purpose: operators fill in different fields and wrap values differently. */
fun parseStopMonitoring(json: String): List<Departure> {
    val deliveries = Json.parseToJsonElement(json).at("Siri", "ServiceDelivery", "StopMonitoringDelivery")
    return deliveries.items().flatMap { it.at("MonitoredStopVisit").items() }.mapNotNull { visit ->
        val journey = visit.at("MonitoredVehicleJourney")
        val call = journey.at("MonitoredCall")
        val expected = call.at("ExpectedDepartureTime").instant() ?: call.at("ExpectedArrivalTime").instant()
        val aimed = call.at("AimedDepartureTime").instant() ?: call.at("AimedArrivalTime").instant()
        val lineId = journey.at("LineRef").text()?.trimEnd(':')?.substringAfterLast(':')
        val time = expected ?: aimed
        if (lineId == null || time == null) return@mapNotNull null
        val statuses = listOf(call.at("DepartureStatus").text(), call.at("ArrivalStatus").text())
        val cancelled = statuses.any { it.equals("cancelled", ignoreCase = true) }
        if (call.at("DepartureBoardingActivity").text() == "noBoarding") {
            // Trains ending here can't be boarded. Cancelled departures are also "noBoarding", but worth showing.
            val departs = (call.at("ExpectedDepartureTime").instant() ?: call.at("AimedDepartureTime").instant()) != null
            val endsHere = journey.at("DestinationRef").text() == visit.at("MonitoringRef").text()
            if (!cancelled || !departs || endsHere) return@mapNotNull null
        }
        Departure(
            lineId = lineId,
            // DirectionRef (Aller/Retour) is unusable: on RER A it groups Chessy (east) with Cergy (west).
            destination = journey.at("DestinationName").text()
                ?: call.at("DestinationDisplay").text()
                ?: journey.at("DirectionName").text()
                ?: "?",
            time = time,
            realtime = expected != null,
            aimed = aimed,
            atStop = call.at("VehicleAtStop").text() == "true",
            cancelled = cancelled,
            platform = listOf("DeparturePlatformName", "ArrivalPlatformName")
                .firstNotNullOfOrNull { key -> call.at(key).text()?.takeIf { it != "unknown" } },
            trainCode = journey.at("JourneyNote").text(),
        )
    }
}

private fun JsonElement?.at(vararg path: String): JsonElement? =
    path.fold(this) { e, key -> (e as? JsonObject)?.get(key) }

private fun JsonElement?.items(): List<JsonElement> = when (this) {
    is JsonArray -> this
    is JsonObject -> listOf(this)
    else -> emptyList()
}

/** Reads "x", {"value":"x"} or [{"value":"x"}]. */
private fun JsonElement?.text(): String? = when (this) {
    is JsonPrimitive -> contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    is JsonObject -> get("value").text()
    is JsonArray -> firstOrNull().text()
    null -> null
}

private fun JsonElement?.instant(): Instant? =
    text()?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

/** Invented departures, used only while there is no API key. */
class SampleSource : DepartureSource {
    override val isSample = true
    private val start = Instant.now()

    override suspend fun departures(stop: StationLine): List<Departure> {
        val now = Instant.now()
        val train = stop.line.mode.isTrain
        val gap = if (train) 420L else if (stop.line.mode == Mode.BUS) 540L else 210L
        val first = (now.epochSecond - start.epochSecond) / gap
        return (first..first + 12).map { i ->
            val aimed = start.plusSeconds(50 + i * gap)
            Departure(
                lineId = stop.line.id,
                destination = if (i % 2 == 0L) "Terminus A" else "Terminus B",
                time = if (train && i % 5 == 3L) aimed.plusSeconds(180) else aimed,
                realtime = i % 7 != 6L,
                aimed = aimed,
                cancelled = train && i % 9 == 4L,
                platform = if (train) "${1 + i % 2}" else null,
                trainCode = if (!train) null else if (i % 2 == 0L) "DEMO" else "TEST",
            )
        }.filter { it.time > now }
    }
}
