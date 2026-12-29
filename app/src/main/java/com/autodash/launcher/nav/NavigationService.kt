package com.autodash.launcher.nav

import android.location.Location
import com.autodash.launcher.data.ManeuverDirection
import com.autodash.launcher.data.NavRoute
import com.autodash.launcher.data.NavStep
import com.autodash.launcher.data.PlaceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class NavigationService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val userAgent = "AutoDashCarLauncher/1.0 (Android; OSM-Navigation)"

    suspend fun searchPlaces(
        query: String,
        nearLat: Double?,
        nearLon: Double?
    ): Result<List<PlaceResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            val viewboxParam = if (nearLat != null && nearLon != null) {
                val delta = 0.25 // ~27 km bias box around current location
                val left = nearLon - delta
                val right = nearLon + delta
                val top = nearLat + delta
                val bottom = nearLat - delta
                "&viewbox=$left,$top,$right,$bottom&bounded=0"
            } else {
                ""
            }

            val url =
                "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&addressdetails=1&limit=12&accept-language=id$viewboxParam"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Server pencarian mengembalikan kode ${response.code}")
                }
                val body = response.body?.string() ?: "[]"
                val arr = JSONArray(body)
                val list = mutableListOf<PlaceResult>()

                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val lat = obj.optString("lat").toDoubleOrNull() ?: continue
                    val lon = obj.optString("lon").toDoubleOrNull() ?: continue
                    val displayName = obj.optString("display_name", "Lokasi")
                    val shortName = obj.optString("name").takeIf { it.isNotBlank() }
                        ?: displayName.substringBefore(",").trim()

                    val dist = if (nearLat != null && nearLon != null) {
                        distanceMeters(nearLat, nearLon, lat, lon)
                    } else {
                        null
                    }
                    list.add(
                        PlaceResult(
                            name = shortName,
                            address = displayName,
                            lat = lat,
                            lon = lon,
                            distanceMeters = dist
                        )
                    )
                }

                if (nearLat != null && nearLon != null) {
                    list.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
                } else {
                    list
                }
            }
        }
    }

    suspend fun calculateRoute(
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
        destinationName: String
    ): Result<NavRoute> = withContext(Dispatchers.IO) {
        runCatching {
            val url = String.format(
                Locale.US,
                "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true",
                startLon, startLat, endLon, endLat
            )

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Server rute mengembalikan kode ${response.code}")
                }
                val body = response.body?.string() ?: throw IllegalStateException("Respons rute kosong")
                val json = JSONObject(body)
                if (json.optString("code") != "Ok") {
                    throw IllegalStateException("Rute tidak ditemukan untuk lokasi tersebut")
                }

                val routes = json.getJSONArray("routes")
                if (routes.length() == 0) {
                    throw IllegalStateException("Tidak ada rute yang tersedia")
                }

                val routeObj = routes.getJSONObject(0)
                val totalDistance = routeObj.optDouble("distance", 0.0)
                val totalDuration = routeObj.optDouble("duration", 0.0)

                val coords = routeObj.getJSONObject("geometry").getJSONArray("coordinates")
                val polyline = ArrayList<GeoPoint>(coords.length())
                for (i in 0 until coords.length()) {
                    val pair = coords.getJSONArray(i)
                    polyline.add(GeoPoint(pair.getDouble(1), pair.getDouble(0)))
                }

                val stepsList = mutableListOf<NavStep>()
                val legs = routeObj.getJSONArray("legs")
                for (l in 0 until legs.length()) {
                    val steps = legs.getJSONObject(l).getJSONArray("steps")
                    for (s in 0 until steps.length()) {
                        val stepObj = steps.getJSONObject(s)
                        val maneuver = stepObj.getJSONObject("maneuver")
                        val locArr = maneuver.getJSONArray("location")
                        val mPoint = GeoPoint(locArr.getDouble(1), locArr.getDouble(0))
                        val mType = maneuver.optString("type", "")
                        val mModifier = maneuver.optString("modifier", "")
                        val roadName = stepObj.optString("name", "")
                        val stepDist = stepObj.optDouble("distance", 0.0)
                        val stepDur = stepObj.optDouble("duration", 0.0)

                        val (instruction, direction) = translateManeuver(mType, mModifier, roadName)
                        stepsList.add(
                            NavStep(
                                instruction = instruction,
                                roadName = roadName,
                                distanceMeters = stepDist,
                                durationSeconds = stepDur,
                                maneuverPoint = mPoint,
                                direction = direction
                            )
                        )
                    }
                }

                NavRoute(
                    destinationName = destinationName,
                    destinationPoint = GeoPoint(endLat, endLon),
                    polylinePoints = polyline,
                    steps = stepsList,
                    totalDistanceMeters = totalDistance,
                    totalDurationSeconds = totalDuration
                )
            }
        }
    }

    private fun translateManeuver(
        type: String,
        modifier: String,
        roadName: String
    ): Pair<String, ManeuverDirection> {
        val roadSuffix = if (roadName.isNotBlank()) " ke $roadName" else ""

        if (type == "arrive") {
            return "Anda telah tiba di tujuan" to ManeuverDirection.ARRIVE
        }
        if (type == "roundabout" || type == "rotary") {
            return "Masuk bundaran lalu lanjut$roadSuffix" to ManeuverDirection.STRAIGHT
        }

        val (actionText, dir) = when (modifier) {
            "left" -> "Belok kiri" to ManeuverDirection.LEFT
            "sharp left" -> "Belok tajam ke kiri" to ManeuverDirection.LEFT
            "slight left" -> "Ambil arah kiri" to ManeuverDirection.LEFT
            "right" -> "Belok kanan" to ManeuverDirection.RIGHT
            "sharp right" -> "Belok tajam ke kanan" to ManeuverDirection.RIGHT
            "slight right" -> "Ambil arah kanan" to ManeuverDirection.RIGHT
            "uturn" -> "Putar balik" to ManeuverDirection.UTURN
            else -> when (type) {
                "depart" -> "Mulai perjalanan" to ManeuverDirection.STRAIGHT
                "merge" -> "Gabung jalur" to ManeuverDirection.STRAIGHT
                "fork" -> "Ikuti percabangan jalan" to ManeuverDirection.STRAIGHT
                else -> "Lurus terus" to ManeuverDirection.STRAIGHT
            }
        }

        return "$actionText$roadSuffix" to dir
    }

    companion object {
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val results = FloatArray(1)
            Location.distanceBetween(lat1, lon1, lat2, lon2, results)
            return results[0].toDouble()
        }

        fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val dLambda = Math.toRadians(lon2 - lon1)
            val y = sin(dLambda) * cos(phi2)
            val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
            val theta = Math.toDegrees(atan2(y, x))
            return ((theta + 360.0) % 360.0).toFloat()
        }

        fun formatDistance(meters: Double): String {
            return when {
                meters < 1000.0 -> {
                    val rounded = ((meters / 10.0).roundToInt() * 10).coerceAtLeast(10)
                    "$rounded m"
                }
                meters < 10000.0 -> String.format(Locale.US, "%.1f km", meters / 1000.0)
                else -> String.format(Locale.US, "%.0f km", meters / 1000.0)
            }
        }

        fun formatDurationAndEta(seconds: Double): String {
            val mins = (seconds / 60.0).roundToInt().coerceAtLeast(1)
            val durStr = if (mins >= 60) {
                val h = mins / 60
                val m = mins % 60
                "${h}j ${m}m"
            } else {
                "$mins mnt"
            }
            val cal = Calendar.getInstance()
            cal.add(Calendar.SECOND, seconds.roundToInt())
            val etaStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(cal.time)
            return "$durStr • Tiba $etaStr"
        }

        fun cardinalIndonesian(bearing: Float): String {
            val dirs = arrayOf("U", "TL", "T", "TG", "S", "BD", "B", "BL")
            val index = (((bearing + 22.5f) % 360f) / 45f).toInt() and 7
            return dirs[index]
        }

        fun minDistanceToPolyline(point: GeoPoint, polyline: List<GeoPoint>): Double {
            if (polyline.isEmpty()) return Double.MAX_VALUE
            var best = Double.MAX_VALUE
            // Sample every 2nd point on long routes for snappy performance
            val step = if (polyline.size > 400) 2 else 1
            var i = 0
            while (i < polyline.size) {
                val p = polyline[i]
                val d = distanceMeters(point.latitude, point.longitude, p.latitude, p.longitude)
                if (d < best) best = d
                i += step
            }
            return best
        }
    }
}
