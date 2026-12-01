package it.cargogiri.data

import android.content.Context
import it.cargogiri.parser.Carrier
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Salva il giro sul telefono (file JSON privato dell'app). */
class StopStore(context: Context) {
    private val file = File(context.filesDir, "giro.json")

    fun load(): List<Stop> = try {
        if (!file.exists()) emptyList() else {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun save(stops: List<Stop>) {
        val arr = JSONArray()
        stops.forEach { arr.put(toJson(it)) }
        val tmp = File(file.parentFile, "giro.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    private fun toJson(s: Stop) = JSONObject().apply {
        put("id", s.id)
        put("carrier", s.carrier.name)
        putOpt("trackingId", s.trackingId)
        putOpt("recipient", s.recipient)
        putOpt("street", s.street)
        putOpt("houseNumber", s.houseNumber)
        putOpt("cap", s.cap)
        putOpt("city", s.city)
        putOpt("extra", s.extra)
        putOpt("sortCode", s.sortCode)
        putOpt("lat", s.lat)
        putOpt("lon", s.lon)
        put("geo", s.geo.name)
        put("status", s.status.name)
        put("needsReview", s.needsReview)
        put("order", s.order)
        put("createdAt", s.createdAt)
    }

    private fun fromJson(o: JSONObject) = Stop(
        id = o.getString("id"),
        carrier = runCatching { Carrier.valueOf(o.getString("carrier")) }.getOrDefault(Carrier.ALTRO),
        trackingId = o.str("trackingId"),
        recipient = o.str("recipient"),
        street = o.str("street"),
        houseNumber = o.str("houseNumber"),
        cap = o.str("cap"),
        city = o.str("city"),
        extra = o.str("extra"),
        sortCode = o.str("sortCode"),
        lat = if (o.has("lat")) o.getDouble("lat") else null,
        lon = if (o.has("lon")) o.getDouble("lon") else null,
        geo = runCatching { GeoStatus.valueOf(o.getString("geo")) }.getOrDefault(GeoStatus.IN_ATTESA),
        status = runCatching { StopStatus.valueOf(o.getString("status")) }.getOrDefault(StopStatus.DA_CONSEGNARE),
        needsReview = o.optBoolean("needsReview", false),
        order = o.optInt("order", 0),
        createdAt = o.optLong("createdAt", System.currentTimeMillis())
    )

    private fun JSONObject.str(key: String): String? =
        if (has(key) && !isNull(key)) getString(key) else null
}

/** Impostazioni semplici della zona di lavoro. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("impostazioni", Context.MODE_PRIVATE)

    var capPrefixes: List<String>
        get() = (prefs.getString("capPrefixes", "401") ?: "401").split(",").map { it.trim() }.filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("capPrefixes", v.joinToString(",")).apply()

    var city: String
        get() = prefs.getString("city", "Bologna") ?: "Bologna"
        set(v) = prefs.edit().putString("city", v).apply()

    /** Centro della zona: aiuta la ricerca degli indirizzi e fa da partenza se manca il GPS. */
    var centerLat: Double
        get() = prefs.getFloat("centerLat", 44.4949f).toDouble()
        set(v) = prefs.edit().putFloat("centerLat", v.toFloat()).apply()

    var centerLon: Double
        get() = prefs.getFloat("centerLon", 11.3426f).toDouble()
        set(v) = prefs.edit().putFloat("centerLon", v.toFloat()).apply()

    /** Aggiunge subito il pacco se l'etichetta è stata letta senza dubbi. */
    var autoAdd: Boolean
        get() = prefs.getBoolean("autoAdd", true)
        set(v) = prefs.edit().putBoolean("autoAdd", v).apply()

    // ---------------- GraphHopper (percorsi reali in bici)
    /** Vuoto = GraphHopper spento. Server proprio: "http://IP:8989". Servizio online: "https://graphhopper.com/api/1". */
    var ghUrl: String
        get() = prefs.getString("ghUrl", "") ?: ""
        set(v) = prefs.edit().putString("ghUrl", v.trim()).apply()

    var ghKey: String
        get() = prefs.getString("ghKey", "") ?: ""
        set(v) = prefs.edit().putString("ghKey", v.trim()).apply()

    /** "cargo_bike" sul server proprio, "bike" su graphhopper.com */
    var ghProfile: String
        get() = prefs.getString("ghProfile", "cargo_bike") ?: "cargo_bike"
        set(v) = prefs.edit().putString("ghProfile", v.trim().ifBlank { "cargo_bike" }).apply()

    /** Minuti medi per ogni consegna (parcheggio, citofono, firma): servono per gli orari di arrivo. */
    var serviceMinutes: Int
        get() = prefs.getInt("serviceMinutes", 3)
        set(v) = prefs.edit().putInt("serviceMinutes", v.coerceIn(0, 30)).apply()

    val ghEnabled: Boolean get() = ghUrl.isNotBlank()

    /** Il piano gratuito di graphhopper.com accetta al massimo 5 punti per richiesta. */
    val ghMaxPoints: Int get() = if (ghUrl.contains("graphhopper.com")) 5 else 50

    /** Parte dalla posizione GPS attuale quando ottimizza. */
    var startFromGps: Boolean
        get() = prefs.getBoolean("startFromGps", true)
        set(v) = prefs.edit().putBoolean("startFromGps", v).apply()
}
