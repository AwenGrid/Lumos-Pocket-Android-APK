package com.awengrid.lumospocket.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class PocketGrimoireEngineTest {

    @Test
    fun offlineReadingComputes24PlanetaryHoursMoonStarsAndPredictions() {
        val fixedNow = Instant.parse("2026-12-18T06:00:00Z")
        val snap = PocketGrimoireEngine.computeOfflineReading(
            latDeg = 29.97526,
            lonDeg = 31.13758,
            locationName = "Great Sphinx of Giza",
            nowUtc = fixedNow,
            zone = ZoneOffset.UTC
        )
        assertEquals(24, snap.allHours.size)
        assertTrue(snap.currentHour.toneHz in 105..216)
        assertTrue(snap.moon.phasePct in 0.0..100.0)
        assertTrue(snap.moon.syzygyN in 0.0..1.0)
        assertTrue(snap.moon.perigeeN in 0.0..1.0)
        assertEquals(5, snap.stars.size)
        assertTrue(snap.stars.any { it.name == "Regulus" })
        assertEquals(5, snap.predictions.size)
        assertTrue(snap.rhc.gridload in 0.0..100.0)
    }

    @Test
    fun rhcSeismicEngineEscalatesUnderGeomagneticStorm() {
        val quiet = PocketGrimoireEngine.computeRhcSeismic(
            windKms = 320.0, bzNt = 2.0, xrayClass = "A", kp = 1.0,
            syzygyN = 0.2, perigeeN = 0.2, usgsWeekCount = 30, usgsShallowSig = 5
        )
        val storm = PocketGrimoireEngine.computeRhcSeismic(
            windKms = 760.0, bzNt = -14.0, xrayClass = "X", kp = 8.0,
            syzygyN = 0.95, perigeeN = 0.90, usgsWeekCount = 60, usgsShallowSig = 25, schumannNorm = 0.9
        )
        assertEquals("GROUNDED", quiet.band)
        assertEquals("DISCHARGE WATCH", storm.band)
        assertTrue(storm.gridload >= 70.0)
    }

    @Test
    fun pcSyncedSummaryParserHandlesLatestJsonPayload() {
        val sample = """
            {"ok":true,"grimoire":{"mode":"human-live-allowlisted","timestamp_local":"Fri 18 Dec 2026",
            "rhc":{"engine":{"gridload":42.5,"band":"CHARGING","cme_i":0.4,"atm_p":0.35,"crustal_s":0.55}},
            "cosmic":{"kp":{"status":"ok","kp":3.0,"label":"quiet"},"wind":{"speed":440.0},"mag":{"bz":-2.1},"xray":{"cls":"C1.4"}},
            "earth":{"usgs":{"status":"ok","count":48,"max_mag":6.1,"shallow_sig":14,"b_value":0.95}}}}
        """.trimIndent()
        val out = PocketGrimoireEngine.formatPcSyncedSummary(sample)
        assertTrue(out.contains("42.5/100"))
        assertTrue(out.contains("CHARGING"))
        assertTrue(out.contains("Kp 3.0"))
        assertTrue(out.contains("USGS 7d: 48"))
    }
}
