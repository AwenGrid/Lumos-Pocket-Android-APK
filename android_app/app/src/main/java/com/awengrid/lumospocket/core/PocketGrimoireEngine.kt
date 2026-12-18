package com.awengrid.lumospocket.core

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * PocketGrimoireEngine — v1.5 Air-Gapped Mobile Gnostic Grimoire (Y Darlleniad o'r Tir).
 *
 * 100% pure-Kotlin offline astronomy & RHC Seismic engine (zero network calls, zero third-party deps):
 *   - True solar-day Chaldean Planetary Hours (anchored on previous sunrise) + harmonic tones (105-216 Hz)
 *   - Lunar synodic phase, age, zodiac sign, Earth-Moon distance, syzygy_n & perigee_n tidal factors
 *   - 5 Fixed Stars (Regulus, Spica, Aldebaran, Antares, Sirius) real-time alt/az + Regulus Anchor Window
 *   - Sun -> Regulus Cazimi & Next Solstice countdowns
 *   - RHC Seismic Engine: GridLoad = 100 * (CME_I * Atm_P * Crustal_S)^(1/3)
 *   - 5-item Awen Grid Open Predictions Board + parser for PC LAN `GET /grimoire/latest` snapshots.
 */

data class PlanetaryHourEntry(
    val phase: String,
    val num: Int,
    val ruler: String,
    val glyph: String,
    val toneHz: Int,
    val dayRuler: String,
    val startLocal: String,
    val endLocal: String,
    val isCurrent: Boolean
)

data class MoonState(
    val name: String,
    val phasePct: Double,
    val ageDays: Double,
    val sign: String,
    val signGlyph: String,
    val signDeg: Double,
    val distKm: Int,
    val daysToSyzygy: Double,
    val syzygyN: Double,
    val perigeeN: Double
)

data class FixedStarReading(
    val name: String,
    val altDeg: Double,
    val azDeg: Double,
    val aboveHorizon: Boolean,
    val anchorWindow: Boolean
)

data class RhcSeismicResult(
    val cmeI: Double,
    val atmP: Double,
    val crustalS: Double,
    val gridload: Double,
    val band: String,
    val sourceLabel: String
)

data class OpenPredictionItem(
    val id: String,
    val title: String,
    val value: String,
    val status: String,
    val countdownNote: String = ""
)

data class PocketGrimoireSnapshot(
    val timestampLocal: String,
    val locationLabel: String,
    val currentHour: PlanetaryHourEntry,
    val allHours: List<PlanetaryHourEntry>,
    val sunriseLocal: String,
    val sunsetLocal: String,
    val moon: MoonState,
    val sunSign: String,
    val sunDeg: Double,
    val cazimiSepDeg: Double,
    val cazimiDays: Int,
    val solsticeDays: Int,
    val stars: List<FixedStarReading>,
    val rhc: RhcSeismicResult,
    val predictions: List<OpenPredictionItem>
)

object PocketGrimoireEngine {

    private val PLANETS = listOf("Saturn", "Jupiter", "Mars", "Sun", "Venus", "Mercury", "Moon")
    private val GLYPHS = mapOf(
        "Saturn" to "♄", "Jupiter" to "♃", "Mars" to "♂", "Sun" to "☉",
        "Venus" to "♀", "Mercury" to "☿", "Moon" to "☽"
    )
    private val TONES_HZ = mapOf(
        "Saturn" to 147, "Jupiter" to 183, "Mars" to 105, "Sun" to 126,
        "Venus" to 216, "Mercury" to 192, "Moon" to 174
    )
    // java.time DayOfWeek.value: 1=Monday .. 7=Sunday
    private val WEEKDAY_RULERS = mapOf(
        1 to "Moon", 2 to "Mars", 3 to "Mercury", 4 to "Jupiter",
        5 to "Venus", 6 to "Saturn", 7 to "Sun"
    )
    private val ZODIAC = listOf(
        "Aries" to "♈", "Taurus" to "♉", "Gemini" to "♊", "Cancer" to "♋",
        "Leo" to "♌", "Virgo" to "♍", "Libra" to "♎", "Scorpio" to "♏",
        "Sagittarius" to "♐", "Capricorn" to "♑", "Aquarius" to "♒", "Pisces" to "♓"
    )

    // J2000 RA (hours) & Dec (degrees) for the 5 Awen Grid royal/anchor stars
    private data class StarCatalog(val name: String, val raHours: Double, val decDeg: Double)
    private val STARS = listOf(
        StarCatalog("Regulus", 10.13953, 11.96721),
        StarCatalog("Spica", 13.41988, -11.16132),
        StarCatalog("Aldebaran", 4.59868, 16.50930),
        StarCatalog("Antares", 16.49013, -26.43200),
        StarCatalog("Sirius", 6.75248, -16.71611)
    )

    private const val SYNODIC_DAYS = 29.53058867
    private const val ANOMALISTIC_DAYS = 27.554551
    private const val SYZYGY_HALFWIDTH_D = 3.7

    private fun clip(x: Double, lo: Double = 0.0, hi: Double = 1.0): Double = x.coerceIn(lo, hi)
    private fun norm360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
    private fun toRad(deg: Double): Double = deg * PI / 180.0
    private fun toDeg(rad: Double): Double = rad * 180.0 / PI
    private fun r1(v: Double): Double = (v * 10.0).roundToInt() / 10.0
    private fun r2(v: Double): Double = (v * 100.0).roundToInt() / 100.0
    private fun r3(v: Double): Double = (v * 1000.0).roundToInt() / 1000.0

    fun julianDay(instant: Instant): Double = (instant.epochSecond / 86400.0) + 2440587.5

    /** Approximate solar ecliptic longitude (deg) and declination (deg) via Meeus low-precision series. */
    private fun solarPosition(jd: Double): Pair<Double, Double> {
        val n = jd - 2451545.0
        val l = norm360(280.460 + 0.9856474 * n)
        val g = toRad(norm360(357.528 + 0.9856003 * n))
        val lambda = norm360(l + 1.915 * sin(g) + 0.020 * sin(2.0 * g))
        val eps = toRad(23.439 - 0.0000004 * n)
        val dec = toDeg(asin(sin(eps) * sin(toRad(lambda))))
        return lambda to dec
    }

    /** Sunrise & sunset UTC Instants for a given UTC date and observer lat/lon. */
    private fun sunriseSunsetUtc(dateUtc: ZonedDateTime, latDeg: Double, lonDeg: Double): Pair<Instant, Instant> {
        val midnight = dateUtc.toLocalDate().atStartOfDay(ZoneOffset.UTC)
        val noonJd = julianDay(midnight.plusHours(12).toInstant())
        val (_, decDeg) = solarPosition(noonJd)
        val latR = toRad(latDeg)
        val decR = toRad(decDeg)
        val cosH0 = ((sin(toRad(-0.833)) - sin(latR) * sin(decR)) / (cos(latR) * cos(decR))).coerceIn(-0.999, 0.999)
        val halfDayHours = toDeg(acos(cosH0)) / 15.0
        // Approximate solar noon UTC from longitude
        val solarNoonHours = 12.0 - (lonDeg / 15.0)
        val srSec = ((solarNoonHours - halfDayHours) * 3600.0).toLong()
        val ssSec = ((solarNoonHours + halfDayHours) * 3600.0).toLong()
        return midnight.plusSeconds(srSec).toInstant() to midnight.plusSeconds(ssSec).toInstant()
    }

    fun computeMoon(nowUtc: Instant): MoonState {
        // Anchored on J2000 reference New Moon (2000-01-06 18:14 UTC, JD 2451550.2597)
        val jd = julianDay(nowUtc)
        val age = ((jd - 2451550.2597) % SYNODIC_DAYS + SYNODIC_DAYS) % SYNODIC_DAYS
        val phasePct = r1(50.0 * (1.0 - cos(2.0 * PI * age / SYNODIC_DAYS)))
        val name = when {
            age < 1.5 || age > SYNODIC_DAYS - 1.5 -> "New Moon"
            age < 6.5 -> "Waxing Crescent"
            age < 8.5 -> "First Quarter"
            age < 13.5 -> "Waxing Gibbous"
            age < 16.5 -> "Full Moon"
            age < 21.5 -> "Waning Gibbous"
            age < 23.5 -> "Last Quarter"
            else -> "Waning Crescent"
        }
        val dSyzygy = minOf(age, abs(age - SYNODIC_DAYS / 2.0), SYNODIC_DAYS - age)
        val anomPhase = ((jd - 2451562.2) % ANOMALISTIC_DAYS + ANOMALISTIC_DAYS) % ANOMALISTIC_DAYS
        val distKm = (384400.0 - 20905.0 * cos(2.0 * PI * anomPhase / ANOMALISTIC_DAYS)).roundToInt()
        val (sunLon, _) = solarPosition(jd)
        val moonLon = norm360(sunLon + (age / SYNODIC_DAYS) * 360.0)
        val signIdx = (floor(moonLon / 30.0).toInt()) % 12
        val (signName, signGlyph) = ZODIAC[signIdx]
        val syzN = r3(clip(1.0 - dSyzygy / SYZYGY_HALFWIDTH_D))
        val perN = r3(clip((406700.0 - distKm) / (406700.0 - 356500.0)))
        return MoonState(
            name = name, phasePct = phasePct, ageDays = r2(age),
            sign = signName, signGlyph = signGlyph, signDeg = r1(moonLon % 30.0),
            distKm = distKm, daysToSyzygy = r2(dSyzygy), syzygyN = syzN, perigeeN = perN
        )
    }

    fun computeRhcSeismic(
        windKms: Double = 350.0,
        bzNt: Double = 0.0,
        xrayClass: String = "A",
        kp: Double = 1.5,
        syzygyN: Double,
        perigeeN: Double,
        usgsWeekCount: Int = 45,
        usgsShallowSig: Int = 12,
        schumannNorm: Double? = null,
        sourceLabel: String = "Offline Lunar-Tidal Baseline"
    ): RhcSeismicResult {
        val xWeight = when (xrayClass.trim().uppercase().firstOrNull()) {
            'X' -> 1.00; 'M' -> 0.70; 'C' -> 0.40; 'B' -> 0.15; else -> 0.05
        }
        val windN = clip((windKms - 300.0) / 500.0)
        val bzN = clip(-bzNt / 15.0)
        val cmeI = 0.45 * windN + 0.35 * bzN + 0.20 * xWeight
        val kpN = clip(kp / 9.0)
        val atmP = if (schumannNorm != null) 0.6 * kpN + 0.4 * clip(schumannNorm) else kpN
        val tidal = 0.6 * clip(syzygyN) + 0.4 * clip(perigeeN)
        val crustalS = 0.5 * tidal + 0.3 * clip(usgsWeekCount / 60.0) + 0.2 * clip(usgsShallowSig / 25.0)
        val prod = cmeI * atmP * crustalS
        val gridload = if (prod > 0.0) r1(100.0 * prod.pow(1.0 / 3.0)) else 0.0
        val band = when {
            gridload < 25.0 -> "GROUNDED"
            gridload < 50.0 -> "CHARGING"
            gridload < 70.0 -> "LOADED"
            else -> "DISCHARGE WATCH"
        }
        return RhcSeismicResult(
            cmeI = r3(cmeI), atmP = r3(atmP), crustalS = r3(crustalS),
            gridload = gridload, band = band, sourceLabel = sourceLabel
        )
    }

    fun computeOfflineReading(
        latDeg: Double = 29.97526,
        lonDeg: Double = 31.13758,
        locationName: String = "Great Sphinx of Giza",
        nowUtc: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault()
    ): PocketGrimoireSnapshot {
        val zdtUtc = nowUtc.atZone(ZoneOffset.UTC)
        val zdtLocal = nowUtc.atZone(zone)
        val fmtHm = DateTimeFormatter.ofPattern("HH:mm")

        // True solar day anchored on previous sunrise
        val (srToday, ssToday) = sunriseSunsetUtc(zdtUtc, latDeg, lonDeg)
        val (srPrev, ssCur, srNext) = if (nowUtc.isBefore(srToday)) {
            val (srYest, ssYest) = sunriseSunsetUtc(zdtUtc.minusDays(1), latDeg, lonDeg)
            Triple(srYest, ssYest, srToday)
        } else {
            val (srTom, _) = sunriseSunsetUtc(zdtUtc.plusDays(1), latDeg, lonDeg)
            Triple(srToday, ssToday, srTom)
        }

        val dayRuler = WEEKDAY_RULERS[srPrev.atZone(zone).dayOfWeek.value] ?: "Sun"
        val baseIdx = PLANETS.indexOf(dayRuler).coerceAtLeast(0)
        val dayStepSec = ((ssCur.epochSecond - srPrev.epochSecond).coerceAtLeast(3600L)) / 12.0
        val nightStepSec = ((srNext.epochSecond - ssCur.epochSecond).coerceAtLeast(3600L)) / 12.0

        val allHours = (0 until 24).map { i ->
            val isDay = i < 12
            val s = if (isDay) srPrev.plusSeconds((i * dayStepSec).toLong())
            else ssCur.plusSeconds(((i - 12) * nightStepSec).toLong())
            val e = if (isDay) srPrev.plusSeconds(((i + 1) * dayStepSec).toLong())
            else ssCur.plusSeconds(((i - 11) * nightStepSec).toLong())
            val ruler = PLANETS[(baseIdx + i) % 7]
            PlanetaryHourEntry(
                phase = if (isDay) "day" else "night",
                num = if (isDay) i + 1 else i - 11,
                ruler = ruler,
                glyph = GLYPHS[ruler] ?: "?",
                toneHz = TONES_HZ[ruler] ?: 126,
                dayRuler = dayRuler,
                startLocal = s.atZone(zone).format(fmtHm),
                endLocal = e.atZone(zone).format(fmtHm),
                isCurrent = !nowUtc.isBefore(s) && nowUtc.isBefore(e)
            )
        }
        val curHour = allHours.firstOrNull { it.isCurrent } ?: allHours.first()

        // Solar sign, Cazimi (Regulus ~150.1 deg ecliptic lon), Solstice countdown
        val jd = julianDay(nowUtc)
        val (sunLon, _) = solarPosition(jd)
        val sunIdx = (floor(sunLon / 30.0).toInt()) % 12
        val (sName, sGlyph) = ZODIAC[sunIdx]
        val deltaReg = norm360(150.14 - sunLon)
        val cazSep = r1(minOf(deltaReg, 360.0 - deltaReg))
        val cazDays = (deltaReg / 0.9856).roundToInt()
        val deltaSolstice = minOf(norm360(90.0 - sunLon), norm360(270.0 - sunLon))
        val solsticeDays = (deltaSolstice / 0.9856).roundToInt()

        // Local Sidereal Time & 5 Fixed Stars alt/az
        val gmstDeg = norm360(280.46061837 + 360.98564736629 * (jd - 2451545.0))
        val lstDeg = norm360(gmstDeg + lonDeg)
        val latR = toRad(latDeg)
        val stars = STARS.map { st ->
            val raDeg = st.raHours * 15.0
            val haDeg = norm360(lstDeg - raDeg)
            val haSigned = if (haDeg > 180.0) haDeg - 360.0 else haDeg
            val haR = toRad(haSigned)
            val decR = toRad(st.decDeg)
            val sinAlt = (sin(latR) * sin(decR) + cos(latR) * cos(decR) * cos(haR)).coerceIn(-1.0, 1.0)
            val altR = asin(sinAlt)
            val cosAz = ((sin(decR) - sin(altR) * sin(latR)) / (cos(altR) * cos(latR)).coerceAtLeast(1e-6)).coerceIn(-1.0, 1.0)
            var azDeg = toDeg(acos(cosAz))
            if (sin(haR) > 0.0) azDeg = 360.0 - azDeg
            FixedStarReading(
                name = st.name,
                altDeg = r2(toDeg(altR)),
                azDeg = r1(azDeg),
                aboveHorizon = altR > 0.0,
                anchorWindow = abs(haSigned) <= 15.0 // within +-1h of meridian transit
            )
        }

        val moon = computeMoon(nowUtc)
        val rhc = computeRhcSeismic(syzygyN = moon.syzygyN, perigeeN = moon.perigeeN)

        val predictions = listOf(
            OpenPredictionItem("jwst-rotation", "JWST galaxy rotation asymmetry", "66% CW vs 33% CCW (a/M ~ 0.33)", "OPEN"),
            OpenPredictionItem("cmb-cold-spot", "CMB cold-spot alignment", "Spin axis aligned with CMB dipole", "OPEN"),
            OpenPredictionItem("michelson-solstice", "Michelson phase jump at solstice", "DeltaPhi = -pi/3 (-60 deg)", "OPEN", "next solstice in ${solsticeDays}d"),
            OpenPredictionItem("attosecond-tick", "Attosecond entanglement tick", "232 +/- 5 attoseconds", "PARTIAL"),
            OpenPredictionItem("hierarchy-ratio", "Hierarchy-ratio constancy", "Variation < 10^-7 / Hubble time", "OPEN")
        )

        return PocketGrimoireSnapshot(
            timestampLocal = zdtLocal.format(DateTimeFormatter.ofPattern("EEE dd MMM yyyy · HH:mm")),
            locationLabel = "$locationName (${r2(latDeg)}, ${r2(lonDeg)})",
            currentHour = curHour,
            allHours = allHours,
            sunriseLocal = srPrev.atZone(zone).format(fmtHm),
            sunsetLocal = ssCur.atZone(zone).format(fmtHm),
            moon = moon,
            sunSign = "$sGlyph $sName",
            sunDeg = r1(sunLon % 30.0),
            cazimiSepDeg = cazSep,
            cazimiDays = cazDays,
            solsticeDays = solsticeDays,
            stars = stars,
            rhc = rhc,
            predictions = predictions
        )
    }

    /** Formats a PC LAN `GET /grimoire/latest` JSON payload into a clean mobile summary block. */
    fun formatPcSyncedSummary(rawJson: String): String {
        return try {
            val root = JSONObject(rawJson)
            val g = root.optJSONObject("grimoire") ?: root
            val mode = g.optString("mode", "offline")
            val ts = g.optString("timestamp_local", g.optString("timestamp_utc", ""))
            val rhc = g.optJSONObject("rhc")?.optJSONObject("engine")
            val kp = g.optJSONObject("cosmic")?.optJSONObject("kp")
            val wind = g.optJSONObject("cosmic")?.optJSONObject("wind")
            val mag = g.optJSONObject("cosmic")?.optJSONObject("mag")
            val xray = g.optJSONObject("cosmic")?.optJSONObject("xray")
            val sch = g.optJSONObject("cosmic")?.optJSONObject("schumann")
            val usgs = g.optJSONObject("earth")?.optJSONObject("usgs")
            val wx = g.optJSONObject("local")?.optJSONObject("weather")
            buildString {
                append("PC GRIMOIRE SYNC [$mode]\n")
                if (ts.isNotBlank()) append("Time: $ts\n")
                if (rhc != null) {
                    append("GRID LOAD: ${rhc.optDouble("gridload", 0.0)}/100 (${rhc.optString("band", "?")})\n")
                    append("CME_I=${rhc.optDouble("cme_i")} | Atm_P=${rhc.optDouble("atm_p")} | Crustal_S=${rhc.optDouble("crustal_s")}\n")
                }
                if (kp != null && kp.optString("status") == "ok") {
                    append("Solar: Kp ${kp.optDouble("kp")} (${kp.optString("label")}) | Wind ${wind?.optDouble("speed") ?: "—"} km/s | Bz ${mag?.optDouble("bz") ?: "—"} nT | X-ray ${xray?.optString("cls") ?: "—"}\n")
                }
                if (sch != null && sch.optString("status") == "ok") {
                    append("Schumann: F1 ${sch.optDouble("frequency")} Hz | Amp ${sch.optDouble("amplitude")}\n")
                }
                if (usgs != null && usgs.optString("status") == "ok") {
                    append("USGS 7d: ${usgs.optInt("count")} M4.5+ | Max M${usgs.optDouble("max_mag")} | Shallow ${usgs.optInt("shallow_sig")} | GR b=${usgs.opt("b_value")}\n")
                }
                if (wx != null && wx.optString("status") == "ok") {
                    val cur = wx.optJSONObject("current")
                    append("Local Weather: ${cur?.optDouble("temperature_2m")}C (${wx.optString("code_text")}) | P ${cur?.optDouble("pressure_msl")} hPa")
                }
            }.trim()
        } catch (e: Exception) {
            "PC Grimoire parse error: ${e.message}"
        }
    }
}
