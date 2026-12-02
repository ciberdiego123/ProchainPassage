package com.prochainpassage

import com.prochainpassage.data.Departure
import com.prochainpassage.data.Mode
import com.prochainpassage.data.Stations
import com.prochainpassage.data.catchable
import com.prochainpassage.data.leaveIn
import com.prochainpassage.data.parseStopMonitoring
import com.prochainpassage.data.walkEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

class DataTest {
    private val stations by lazy { Stations.parse(File("src/main/assets/stations.json").readText()) }

    @Test
    fun searchIgnoresAccentsAndPrefersTheRailStation() {
        val first = stations.search("chatelet").first()
        assertEquals("71264", first.id)
        assertTrue(first.lines.any {
            it.line.mode == Mode.METRO && it.line.name == "14" && it.areas == listOf("42587")
        })
        assertEquals("73626", stations.search("gare de lyon").first().id)
    }

    @Test
    fun nearestFindsTheStationYouAreAt() {
        assertTrue(stations.nearest(48.84844, 2.39608).any { it.first.name == "Nation" })
        assertTrue(stations.nearest(37.422, -122.084).isEmpty())
    }

    // Shapes seen in real PRIM responses for Gare de Lyon on 2026-12-02.
    @Test
    fun hidesTrainsThatCannotBeBoarded() {
        fun visit(dest: String, destRef: String, boarding: String, status: String, departure: String) =
            """{"MonitoringRef":{"value":"STIF:StopArea:SP:470195:"},"MonitoredVehicleJourney":{
            "LineRef":{"value":"STIF:Line::C01728:"},"DestinationRef":{"value":"STIF:StopArea:SP:$destRef:"},
            "DestinationName":[{"value":"$dest"}],"MonitoredCall":{"ExpectedArrivalTime":"2026-12-02T11:16:11.000Z",
            "ExpectedDepartureTime":"$departure","DepartureStatus":"$status","DepartureBoardingActivity":"$boarding",
            "ArrivalPlatformName":{"value":"unknown"},"DeparturePlatformName":{"value":"unknown"}}}}"""
        val t = "2026-12-02T11:18:10.000Z"
        val found = parseStopMonitoring(
            """{"Siri":{"ServiceDelivery":{"StopMonitoringDelivery":[{"MonitoredStopVisit":[
            ${visit("Creil", "1", "boarding", "onTime", t)},
            ${visit("Paris Gare de Lyon", "470195", "noBoarding", "onTime", "")},
            ${visit("Paris Gare de Lyon", "470195", "noBoarding", "onTime", t)},
            ${visit("Melun", "47909", "noBoarding", "cancelled", t)}]}]}}}"""
        )
        assertEquals(listOf("Creil", "Melun"), found.map { it.destination })
        assertTrue(found[1].cancelled)
        assertNull(found[0].platform)
    }

    // Hand-written variants, to keep the parser lenient.
    @Test
    fun parsesSiriVariants() {
        val d = parseStopMonitoring(
            """{"Siri":{"ServiceDelivery":{"StopMonitoringDelivery":[{"MonitoredStopVisit":[
            {"MonitoredVehicleJourney":{"LineRef":{"value":"STIF:Line::C01742:"},
              "DestinationName":[{"value":"Cergy"}],"JourneyNote":[{"value":"UPAC"}],
              "MonitoredCall":{"VehicleAtStop":false,"ArrivalPlatformName":{"value":"2"},
                "ExpectedDepartureTime":"2026-12-02T10:05:00.000Z",
                "AimedDepartureTime":"2026-12-02T10:02:00.000Z","DepartureStatus":"onTime"}}},
            {"MonitoredVehicleJourney":{"LineRef":{"value":"STIF:Line::C01742:"},"DestinationName":[],
              "MonitoredCall":{"DestinationDisplay":[{"value":"Poissy"}],
                "AimedDepartureTime":"2026-12-02T11:10:00+01:00","DepartureStatus":"cancelled"}}},
            {"MonitoredVehicleJourney":{"LineRef":{"value":"STIF:Line::C01742:"},"MonitoredCall":{}}}
            ]}]}}}"""
        )
        assertEquals(2, d.size)
        assertEquals("C01742", d[0].lineId)
        assertEquals("Cergy", d[0].destination)
        assertEquals("2", d[0].platform)
        assertEquals("UPAC", d[0].trainCode)
        assertEquals(3, d[0].delayMinutes())
        assertTrue(d[0].realtime)
        assertEquals("Poissy", d[1].destination)
        assertEquals(Instant.parse("2026-12-02T10:10:00Z"), d[1].time)
        assertTrue(d[1].cancelled && !d[1].realtime)
        assertTrue(parseStopMonitoring("{}").isEmpty())
    }

    @Test
    fun walkEstimateRoundsUp() {
        assertEquals(0, walkEstimate(0))
        assertEquals(1, walkEstimate(50))
        assertEquals(9, walkEstimate(500)) // 650 m of streets at 80 m/min = 8.1
    }

    @Test
    fun leaveTimeNeverOverpromises() {
        val now = Instant.parse("2026-12-02T10:00:00Z")
        val d = Departure("x", "y", now.plusSeconds(479), realtime = true)
        assertEquals(7, d.minutes(now))
        assertEquals(2L, leaveIn(d, 5, now))
        assertNull(leaveIn(d, 8, now))
        assertNull(leaveIn(d.copy(cancelled = true), 5, now))
        val later = d.copy(time = now.plusSeconds(900))
        val tooSoon = d.copy(time = now.plusSeconds(60))
        assertEquals(listOf(d, later), catchable(listOf(later, tooSoon, d), 5, now))
    }
}
