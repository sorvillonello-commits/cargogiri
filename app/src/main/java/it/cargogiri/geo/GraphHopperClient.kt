package it.cargogiri.geo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Collegamento a GraphHopper, in due modi:
 *  - server proprio (gratis, profilo "cargo_bike", vedi cartella server/): baseUrl = "http://IP:8989", nessuna chiave;
 *  - servizio graphhopper.com: baseUrl = "https://graphhopper.com/api/1", chiave obbligatoria, profilo "bike".
 *    Attenzione: il piano gratuito di graphhopper.com è solo per uso non commerciale ed è limitato a 5 punti per richiesta.
 */
class GraphHopperClient(
    private val baseUrl: String,
    private val apiKey: String?,
    private val profile: String,
    /** punti massimi per richiesta: i giri lunghi vengono spezzati in tratti */
    private val maxPointsPerRequest: Int
) {

    suspend fun route(points: List<LatLon>): Result<BikeRoute> = withContext(Dispatchers.IO) {
        runCatching {
            require(points.size >= 2) { "Servono almeno 2 punti" }
            val parts = RouteParts.chunks(points, maxPointsPerRequest).map { requestRoute(it) }
            RouteParts.merge(parts)
        }
    }

    private fun requestRoute(points: List<LatLon>): BikeRoute {
        val body = JSONObject().apply {
            put("profile", profile)
            put("points", JSONArray().apply { points.forEach { put(JSONArray().put(it.lon).put(it.lat)) } })
            put("points_encoded", false)
            put("instructions", false)
            put("locale", "it")
            put("details", JSONArray().put("leg_time").put("leg_distance"))
        }
        val keyParam = if (apiKey.isNullOrBlank()) "" else "?key=$apiKey"
        val conn = URL(baseUrl.trimEnd('/') + "/route" + keyParam).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty()
            throw IllegalStateException(
                when (code) {
                    401 -> "Chiave GraphHopper non valida"
                    429 -> "Limite giornaliero di GraphHopper raggiunto"
                    else -> "GraphHopper ($code): ${msg.ifBlank { "errore" }}"
                }
            )
        }

        val path = JSONObject(text).getJSONArray("paths").getJSONObject(0)
        val coords = path.getJSONObject("points").getJSONArray("coordinates")
        val geometry = (0 until coords.length()).map { i ->
            val c = coords.getJSONArray(i); LatLon(c.getDouble(1), c.getDouble(0))
        }
        val details = path.optJSONObject("details")
        return BikeRoute(
            geometry = geometry,
            distanceMeters = path.getDouble("distance"),
            timeMillis = path.getLong("time"),
            legTimesMillis = legValues(details?.optJSONArray("leg_time"), points.size - 1).map { it.toLong() },
            legDistancesMeters = legValues(details?.optJSONArray("leg_distance"), points.size - 1)
        )
    }

    /** I dettagli "leg_*" sono una lista di [da, a, valore], uno per tratto. */
    private fun legValues(arr: JSONArray?, legs: Int): List<Double> {
        if (arr == null || arr.length() != legs) return List(legs) { 0.0 }
        return (0 until arr.length()).map { arr.getJSONArray(it).getDouble(2) }
    }
}
