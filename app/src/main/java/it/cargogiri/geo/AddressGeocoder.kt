package it.cargogiri.geo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GeoResult(val lat: Double, val lon: Double, val exact: Boolean)

/**
 * Trasforma un indirizzo in coordinate con servizi OpenStreetMap gratuiti:
 *  1. Photon (komoot)  2. Nominatim (OpenStreetMap) come riserva.
 *
 * I server pubblici hanno limiti d'uso ("fair use"): vanno bene per provare e per pochi corrieri.
 * Per un uso con molti corrieri conviene un proprio server Photon (vedi README): basta cambiare
 * [photonUrl].
 */
class AddressGeocoder(
    private val photonUrl: String = "https://photon.komoot.io/api/",
    private val nominatimUrl: String = "https://nominatim.openstreetmap.org/search",
    private val userAgent: String = "CargoGiri/0.1 (app corrieri cargo bike)"
) {
    private val nominatimLock = Mutex()
    private var lastNominatimCall = 0L

    suspend fun geocode(
        street: String?, number: String?, cap: String?, city: String?,
        biasLat: Double, biasLon: Double
    ): GeoResult? = withContext(Dispatchers.IO) {
        if (street.isNullOrBlank() && cap.isNullOrBlank()) return@withContext null
        photon(street, number, cap, city, biasLat, biasLon) ?: nominatim(street, number, cap, city)
    }

    private fun photon(street: String?, number: String?, cap: String?, city: String?, lat: Double, lon: Double): GeoResult? {
        val q = listOfNotNull(
            listOfNotNull(street, number).joinToString(" ").ifBlank { null }, cap, city
        ).joinToString(", ")
        val url = "$photonUrl?q=${enc(q)}&limit=5&lang=it&lat=$lat&lon=$lon"
        val json = get(url) ?: return null
        val features = JSONObject(json).optJSONArray("features") ?: return null
        var fallback: GeoResult? = null
        for (i in 0 until features.length()) {
            val f = features.getJSONObject(i)
            val p = f.getJSONObject("properties")
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val pc = p.optString("postcode")
            val hn = p.optString("housenumber")
            val result = GeoResult(c.getDouble(1), c.getDouble(0), exact = hn.isNotBlank())
            val capOk = cap.isNullOrBlank() || pc.isBlank() || pc == cap
            if (!capOk) continue
            if (result.exact && sameNumber(hn, number)) return result
            if (fallback == null) fallback = result.copy(exact = false)
        }
        return fallback
    }

    private suspend fun nominatim(street: String?, number: String?, cap: String?, city: String?): GeoResult? {
        // Nominatim chiede al massimo 1 richiesta al secondo
        nominatimLock.withLock {
            val wait = 1100 - (System.currentTimeMillis() - lastNominatimCall)
            if (wait > 0) delay(wait)
            lastNominatimCall = System.currentTimeMillis()
        }
        val params = buildList {
            val s = listOfNotNull(number, street).joinToString(" ")
            if (s.isNotBlank()) add("street=${enc(s)}")
            if (!cap.isNullOrBlank()) add("postalcode=${enc(cap)}")
            if (!city.isNullOrBlank()) add("city=${enc(city)}")
            add("countrycodes=it")
            add("format=jsonv2")
            add("limit=1")
            add("addressdetails=1")
        }.joinToString("&")
        val json = get("$nominatimUrl?$params") ?: return null
        val arr = JSONArray(json)
        if (arr.length() == 0) return null
        val o = arr.getJSONObject(0)
        val hasNumber = o.optJSONObject("address")?.optString("house_number").orEmpty().isNotBlank()
        return GeoResult(o.getString("lat").toDouble(), o.getString("lon").toDouble(), hasNumber)
    }

    private fun sameNumber(found: String, wanted: String?): Boolean {
        if (wanted.isNullOrBlank()) return true
        val a = found.lowercase().replace(" ", "")
        val b = wanted.lowercase().replace(" ", "")
        return a == b || a.takeWhile { it.isDigit() } == b.takeWhile { it.isDigit() }
    }

    private fun get(url: String): String? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("Accept-Language", "it")
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
    } catch (e: Exception) {
        null
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
