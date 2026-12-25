package app.expressiveclock.widget

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object WidgetWeatherHelper {

    enum class WeatherIconKind {
        LOADING,
        LOADING_0,
        LOADING_1,
        LOADING_2,
        LOADING_3,
        LOADING_4,
        LOADING_5,
        LOADING_6,
        LOADING_7,
        LOADING_8,
        LOADING_9,
        LOADING_DONE,
        CLEAR_DAY,
        CLEAR_NIGHT,
        PARTLY_CLOUDY_DAY,
        PARTLY_CLOUDY_NIGHT,
        CLOUDY,
        FOG,
        RAIN,
        SNOW,
        STORM,
    }

    data class ParsedBadge(
        val iconKind: WeatherIconKind?,
        val isDay: Boolean,
        val label: String,
    )

    private const val BADGE_SEPARATOR = "|"
    private const val PREFS_NAME = "widget_weather_cache"
    private const val KEY_TEMP = "weather_temp_blended"
    private const val KEY_SYMBOL = "weather_symbol_blended"
    private const val KEY_UPDATED_AT = "updated_at_blended"
    private const val KEY_LAST_LAT = "last_lat"
    private const val KEY_LAST_LON = "last_lon"
    private const val CACHE_TTL_MS = 15 * 60 * 1000L // 15 minutes

    // Mesoscale boundary-layer correlation window: 50 km max radius, full station trust within 15 km
    private const val SEARCH_RADIUS_DEG = 0.50
    private const val FULL_METAR_TRUST_KM = 15.0
    private const val MAX_AIRPORT_DISTANCE_KM = 50.0
    private const val LOCAL_SKY_PRIORITY_KM = 25.0

    suspend fun getWeatherBadge(context: Context, forceRefresh: Boolean = false): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastUpdated = prefs.getLong(KEY_UPDATED_AT, 0L)
        val now = System.currentTimeMillis()
        val hasCached = prefs.contains(KEY_TEMP) && prefs.contains(KEY_SYMBOL)

        if (!forceRefresh && hasCached && (now - lastUpdated) < CACHE_TTL_MS) {
            return formatCached(prefs)
        }

        val fresh = fetchWeather(context, prefs, activeLocation = forceRefresh)
        if (fresh != null) {
            prefs.edit()
                .putInt(KEY_TEMP, fresh.temp)
                .putString(KEY_SYMBOL, fresh.symbolCode)
                .putLong(KEY_UPDATED_AT, now)
                .apply()
            val (kind, isDay) = symbolCodeToKindAndDay(fresh.symbolCode)
            return buildBadge(kind, isDay, fresh.temp)
        }

        return if (hasCached) formatCached(prefs) else ""
    }

    fun parseBadge(badge: String): ParsedBadge {
        if (!badge.startsWith("ICON:")) return ParsedBadge(null, true, badge)
        val parts = badge.removePrefix("ICON:").split(BADGE_SEPARATOR)
        return when {
            parts.size >= 3 -> {
                val kind = runCatching { WeatherIconKind.valueOf(parts[0]) }.getOrNull()
                val isDay = parts[1].equals("D", ignoreCase = true)
                ParsedBadge(kind, isDay, parts[2])
            }
            parts.size == 2 -> {
                val kind = runCatching { WeatherIconKind.valueOf(parts[0]) }.getOrNull()
                val isDay = kind != WeatherIconKind.CLEAR_NIGHT && kind != WeatherIconKind.PARTLY_CLOUDY_NIGHT
                ParsedBadge(kind, isDay, parts[1])
            }
            else -> ParsedBadge(null, true, badge)
        }
    }

    private fun buildBadge(kind: WeatherIconKind, isDay: Boolean, temp: Int): String {
        val dayFlag = if (isDay) "D" else "N"
        return listOf("ICON:" + kind.name, dayFlag, temp.toString() + "°")
            .joinToString(BADGE_SEPARATOR)
    }

    private fun formatCached(prefs: android.content.SharedPreferences): String {
        val temp = prefs.getInt(KEY_TEMP, 0)
        val symbol = prefs.getString(KEY_SYMBOL, "clearsky_day") ?: "clearsky_day"
        val (kind, isDay) = symbolCodeToKindAndDay(symbol)
        return buildBadge(kind, isDay, temp)
    }

    private data class WeatherSnapshot(
        val temp: Int,
        val symbolCode: String,
    )

    private data class MetarObservation(
        val tempCelsius: Double,
        val symbolCode: String,
        val distanceKm: Double,
    )

    private data class MetNorwayForecast(
        val tempCelsius: Double,
        val symbolCode: String,
    )

    private suspend fun fetchWeather(
        context: Context,
        prefs: android.content.SharedPreferences,
        activeLocation: Boolean,
    ): WeatherSnapshot? = withContext(Dispatchers.IO) {
        val (userLat, userLon) = resolveCoordinates(context, prefs, activeLocation)

        // Query nearest airport METAR (within 50 km) and local MET Norway point forecast in parallel
        val metarDeferred = async { fetchNearestAirportMetar(userLat, userLon) }
        val metNorwayDeferred = async { fetchFromMetNorway(userLat, userLon) }

        val metar = metarDeferred.await()
        val metNorway = metNorwayDeferred.await()

        when {
            metar != null && metNorway != null -> {
                val metarWeight = computeMetarWeight(metar.distanceKm)
                val blendedTempCelsius =
                    (metar.tempCelsius * metarWeight) + (metNorway.tempCelsius * (1.0 - metarWeight))
                val chosenSymbol = if (metar.distanceKm <= LOCAL_SKY_PRIORITY_KM) {
                    metar.symbolCode
                } else {
                    metNorway.symbolCode
                }
                WeatherSnapshot(
                    temp = ceil(blendedTempCelsius).toInt(),
                    symbolCode = chosenSymbol,
                )
            }
            metar != null -> WeatherSnapshot(
                temp = ceil(metar.tempCelsius).toInt(),
                symbolCode = metar.symbolCode,
            )
            metNorway != null -> WeatherSnapshot(
                temp = ceil(metNorway.tempCelsius).toInt(),
                symbolCode = metNorway.symbolCode,
            )
            else -> null
        }
    }

    private fun computeMetarWeight(distanceKm: Double): Double {
        if (distanceKm <= FULL_METAR_TRUST_KM) return 1.0
        if (distanceKm >= MAX_AIRPORT_DISTANCE_KM) return 0.0
        val span = MAX_AIRPORT_DISTANCE_KM - FULL_METAR_TRUST_KM
        return (1.0 - ((distanceKm - FULL_METAR_TRUST_KM) / span)).coerceIn(0.0, 1.0)
    }

    private fun fetchNearestAirportMetar(userLat: Double, userLon: Double): MetarObservation? = runCatching {
        val latMin = String.format(Locale.US, "%.4f", (userLat - SEARCH_RADIUS_DEG).coerceAtLeast(-90.0))
        val lonMin = String.format(Locale.US, "%.4f", (userLon - SEARCH_RADIUS_DEG).coerceAtLeast(-180.0))
        val latMax = String.format(Locale.US, "%.4f", (userLat + SEARCH_RADIUS_DEG).coerceAtMost(90.0))
        val lonMax = String.format(Locale.US, "%.4f", (userLon + SEARCH_RADIUS_DEG).coerceAtMost(180.0))

        val urlStr = "https://aviationweather.gov/api/data/metar?bbox=$latMin,$lonMin,$latMax,$lonMax&format=json"
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "ExpressiveClockWidget/1.0")
            setRequestProperty("Accept", "application/json")
        }

        val status = conn.responseCode
        if (status !in 200..299 || status == 204) {
            conn.disconnect()
            return@runCatching null
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        if (body.isBlank()) return@runCatching null

        val arr = JSONArray(body)
        if (arr.length() == 0) return@runCatching null

        var closestObs: JSONObject? = null
        var bestDistanceKm = Double.MAX_VALUE

        for (i in 0 until arr.length()) {
            val obs = arr.optJSONObject(i) ?: continue
            if (!obs.has("temp") || obs.isNull("temp")) continue

            val stationLat = obs.optDouble("lat", Double.NaN)
            val stationLon = obs.optDouble("lon", Double.NaN)
            if (stationLat.isNaN() || stationLon.isNaN()) continue

            val distKm = haversineKm(userLat, userLon, stationLat, stationLon)
            if (distKm <= MAX_AIRPORT_DISTANCE_KM && distKm < bestDistanceKm) {
                bestDistanceKm = distKm
                closestObs = obs
            }
        }

        val chosen = closestObs ?: return@runCatching null
        val tempCelsius = chosen.getDouble("temp")
        val wxString = chosen.optString("wxString", "").uppercase(Locale.US)
        val clouds = chosen.optJSONArray("clouds")
        val topCover = if (clouds != null && clouds.length() > 0) {
            clouds.getJSONObject(clouds.length() - 1).optString("cover", "").uppercase(Locale.US)
        } else {
            ""
        }

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val suffix = if (hour in 6..17) "_day" else "_night"

        val baseSymbol = when {
            wxString.contains("TS") -> "thunderstorm"
            wxString.contains("SN") || wxString.contains("SG") -> "snow"
            wxString.contains("RA") || wxString.contains("DZ") -> "rain"
            wxString.contains("FG") || wxString.contains("BR") || wxString.contains("HZ") -> "fog"
            topCover == "OVC" -> "cloudy"
            topCover == "BKN" -> "partlycloudy$suffix"
            topCover == "SCT" || topCover == "FEW" -> "fair$suffix"
            else -> "clearsky$suffix"
        }

        MetarObservation(
            tempCelsius = tempCelsius,
            symbolCode = baseSymbol,
            distanceKm = bestDistanceKm,
        )
    }.getOrNull()

    private fun fetchFromMetNorway(rawLat: Double, rawLon: Double): MetNorwayForecast? = runCatching {
        val lat = String.format(Locale.US, "%.4f", rawLat)
        val lon = String.format(Locale.US, "%.4f", rawLon)
        val urlStr = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=$lat&lon=$lon"

        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 3000
            readTimeout = 3000
            requestMethod = "GET"
            setRequestProperty(
                "User-Agent",
                "ExpressiveClockWidget/1.0 (https://github.com/expressiveclock/widget)"
            )
            setRequestProperty("Accept", "application/json")
        }

        if (conn.responseCode !in 200..299) {
            conn.disconnect()
            return@runCatching null
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()

        val root = JSONObject(body)
        val timeseries = root.getJSONObject("properties").getJSONArray("timeseries")
        if (timeseries.length() == 0) return@runCatching null

        val currentEntry = timeseries.getJSONObject(0)
        val data = currentEntry.getJSONObject("data")
        val details = data.getJSONObject("instant").getJSONObject("details")
        val tempCelsius = details.getDouble("air_temperature")

        val symbolCode = data.optJSONObject("next_1_hours")
            ?.optJSONObject("summary")
            ?.optString("symbol_code")
            ?.takeIf { it.isNotBlank() }
            ?: data.optJSONObject("next_6_hours")
                ?.optJSONObject("summary")
                ?.optString("symbol_code")
                ?.takeIf { it.isNotBlank() }
            ?: "clearsky_day"

        MetNorwayForecast(tempCelsius = tempCelsius, symbolCode = symbolCode)
    }.getOrNull()

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    private suspend fun resolveCoordinates(
        context: Context,
        prefs: android.content.SharedPreferences,
        activeLocation: Boolean,
    ): Pair<Double, Double> {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val lm = if (hasFine || hasCoarse) {
            context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        } else null

        if (lm != null && activeLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val fresh = withTimeoutOrNull(1100L) {
                coroutineScope {
                    val netDeferred = async { requestSingleLocation(context, lm, LocationManager.NETWORK_PROVIDER) }
                    val gpsDeferred = if (hasFine) {
                        async { requestSingleLocation(context, lm, LocationManager.GPS_PROVIDER) }
                    } else null

                    select<Location?> {
                        netDeferred.onAwait { loc ->
                            if (loc != null) {
                                gpsDeferred?.cancel()
                                loc
                            } else {
                                gpsDeferred?.await()
                            }
                        }
                        if (gpsDeferred != null) {
                            gpsDeferred.onAwait { loc ->
                                if (loc != null) {
                                    netDeferred.cancel()
                                    loc
                                } else {
                                    netDeferred.await()
                                }
                            }
                        }
                    }
                }
            }
            if (fresh != null) {
                saveLastCoordinates(prefs, fresh.latitude, fresh.longitude)
                return fresh.latitude to fresh.longitude
            }
        }

        if (lm != null) {
            val lastProviders = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )
            var best: Location? = null
            for (provider in lastProviders) {
                @Suppress("MissingPermission")
                val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
                if (best == null || loc.time > best.time) best = loc
            }
            if (best != null) {
                saveLastCoordinates(prefs, best.latitude, best.longitude)
                return best.latitude to best.longitude
            }
        }

        val savedLat = prefs.getString(KEY_LAST_LAT, null)?.toDoubleOrNull()
        val savedLon = prefs.getString(KEY_LAST_LON, null)?.toDoubleOrNull()
        if (savedLat != null && savedLon != null) {
            return savedLat to savedLon
        }

        return 12.9716 to 77.5946
    }

    private fun saveLastCoordinates(prefs: android.content.SharedPreferences, lat: Double, lon: Double) {
        prefs.edit()
            .putString(KEY_LAST_LAT, lat.toString())
            .putString(KEY_LAST_LON, lon.toString())
            .apply()
    }

    @Suppress("MissingPermission")
    private suspend fun requestSingleLocation(
        context: Context,
        lm: LocationManager,
        provider: String,
    ): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (runCatching { !lm.isProviderEnabled(provider) }.getOrDefault(true)) return null
        return suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            runCatching {
                lm.getCurrentLocation(
                    provider,
                    signal,
                    ContextCompat.getMainExecutor(context),
                ) { location ->
                    if (cont.isActive) cont.resume(location)
                }
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun symbolCodeToKindAndDay(symbolCode: String): Pair<WeatherIconKind, Boolean> {
        val normalized = symbolCode.lowercase(Locale.US)
        val isDay = when {
            normalized.endsWith("_night") -> false
            normalized.endsWith("_day") || normalized.endsWith("_polartwilight") -> true
            else -> {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                hour in 6..17
            }
        }
        val base = normalized
            .removeSuffix("_day")
            .removeSuffix("_night")
            .removeSuffix("_polartwilight")

        val kind = when {
            base.contains("thunder") -> WeatherIconKind.STORM
            base.contains("snow") || base.contains("sleet") -> WeatherIconKind.SNOW
            base.contains("rain") || base.contains("drizzle") -> WeatherIconKind.RAIN
            base == "fog" -> WeatherIconKind.FOG
            base == "cloudy" -> WeatherIconKind.CLOUDY
            base == "partlycloudy" -> if (isDay) WeatherIconKind.PARTLY_CLOUDY_DAY else WeatherIconKind.PARTLY_CLOUDY_NIGHT
            base == "clearsky" || base == "fair" -> if (isDay) WeatherIconKind.CLEAR_DAY else WeatherIconKind.CLEAR_NIGHT
            else -> if (isDay) WeatherIconKind.PARTLY_CLOUDY_DAY else WeatherIconKind.CLEAR_NIGHT
        }
        return kind to isDay
    }
}