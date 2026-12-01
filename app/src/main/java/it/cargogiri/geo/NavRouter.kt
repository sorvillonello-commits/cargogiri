package it.cargogiri.geo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Una manovra del percorso.
 * [turn] usa la numerazione di GraphHopper: -3 stretta a sx, -2 sx, -1 leggera sx, 0 dritto,
 * 1 leggera dx, 2 dx, 3 stretta dx, 4 arrivo, 6 rotonda, -7 tieni sx, 7 tieni dx, -98 inversione.
 */
data class NavStep(val text: String, val turn: Int, val geomIndex: Int)

/** Percorso in bici da seguire con la navigazione dentro l'app. */
data class NavRoute(
    val geometry: List<LatLon>,
    val distanceMeters: Double,
    val durationMillis: Long,
    val steps: List<NavStep>
) {
    /** distanza percorsa lungo la linea fino al punto i */
    val cumulative: DoubleArray by lazy {
        val c = DoubleArray(geometry.size)
        for (i in 1 until geometry.size) c[i] = c[i - 1] + RouteOptimizer.distanceMeters(geometry[i - 1], geometry[i])
        c
    }
}

/** Dove sei rispetto al percorso. */
data class NavProgress(
    /** metri percorsi lungo la linea */
    val along: Double,
    /** metri di distanza dalla linea (per capire se sei uscito dal percorso) */
    val offRoute: Double
)

object NavMath {
    /** Proietta la posizione sulla linea del percorso. */
    fun progress(route: NavRoute, p: LatLon): NavProgress {
        val g = route.geometry
        if (g.size < 2) return NavProgress(0.0, RouteOptimizer.distanceMeters(p, g.firstOrNull() ?: p))
        val kx = 111_320.0 * cos(Math.toRadians(p.lat))
        val ky = 110_540.0
        var best = Double.MAX_VALUE
        var bestAlong = 0.0
        for (i in 0 until g.size - 1) {
            val ax = (g[i].lon - p.lon) * kx; val ay = (g[i].lat - p.lat) * ky
            val bx = (g[i + 1].lon - p.lon) * kx; val by = (g[i + 1].lat - p.lat) * ky
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx; val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (d < best) {
                best = d
                bestAlong = route.cumulative[i] + t * sqrt(len2)
            }
        }
        return NavProgress(bestAlong, best)
    }

    /** Prossima manovra dopo il punto [along] e quanti metri mancano per arrivarci. */
    fun nextStep(route: NavRoute, along: Double): Pair<NavStep, Double>? {
        val c = route.cumulative
        return route.steps
            .firstOrNull { it.geomIndex in c.indices && c[it.geomIndex] > along + 5 }
            ?.let { it to (c[it.geomIndex] - along) }
    }
}

/**
 * Calcola il percorso in bici da A a B con le indicazioni in italiano.
 * Se è impostato GraphHopper usa quello (profilo cargo bike), altrimenti il servizio
 * pubblico gratuito di OpenStreetMap per le bici (routing.openstreetmap.de).
 */
class NavRouter(private val ghUrl: String, private val ghKey: String?, private val ghProfile: String) {

    suspend fun route(from: LatLon, to: LatLon): Result<NavRoute> = withContext(Dispatchers.IO) {
        runCatching {
            if (ghUrl.isNotBlank()) {
                runCatching { graphHopper(from, to) }.getOrElse { osm(from, to) }
            } else osm(from, to)
        }
    }

    // ---------------- GraphHopper ----------------
    private fun graphHopper(from: LatLon, to: LatLon): NavRoute {
        val body = JSONObject().apply {
            put("profile", ghProfile)
            put("points", JSONArray().put(JSONArray().put(from.lon).put(from.lat)).put(JSONArray().put(to.lon).put(to.lat)))
            put("points_encoded", false)
            put("instructions", true)
            put("locale", "it")
        }
        val keyParam = if (ghKey.isNullOrBlank()) "" else "?key=$ghKey"
        val text = http(ghUrl.trimEnd('/') + "/route" + keyParam, body.toString())
        val path = JSONObject(text).getJSONArray("paths").getJSONObject(0)
        val coords = path.getJSONObject("points").getJSONArray("coordinates")
        val geometry = (0 until coords.length()).map { i -> coords.getJSONArray(i).let { LatLon(it.getDouble(1), it.getDouble(0)) } }
        val ins = path.optJSONArray("instructions") ?: JSONArray()
        val steps = (0 until ins.length()).map { i ->
            val o = ins.getJSONObject(i)
            NavStep(
                text = o.optString("text"),
                turn = o.optInt("sign", 0),
                geomIndex = o.getJSONArray("interval").getInt(0)
            )
        }.drop(1) // la prima è "Parti"
        return NavRoute(geometry, path.getDouble("distance"), path.getLong("time"), steps)
    }

    // ---------------- OpenStreetMap (OSRM bici) ----------------
    private fun osm(from: LatLon, to: LatLon): NavRoute {
        val url = "https://routing.openstreetmap.de/routed-bike/route/v1/driving/" +
            "${from.lon},${from.lat};${to.lon},${to.lat}?overview=full&geometries=geojson&steps=true"
        val json = JSONObject(http(url, null))
        if (json.optString("code") != "Ok") throw IllegalStateException("Percorso non trovato")
        val r = json.getJSONArray("routes").getJSONObject(0)
        val coords = r.getJSONObject("geometry").getJSONArray("coordinates")
        val geometry = (0 until coords.length()).map { i -> coords.getJSONArray(i).let { LatLon(it.getDouble(1), it.getDouble(0)) } }
        val legSteps = r.getJSONArray("legs").getJSONObject(0).getJSONArray("steps")
        val steps = mutableListOf<NavStep>()
        var searchFrom = 0
        for (i in 0 until legSteps.length()) {
            val s = legSteps.getJSONObject(i)
            val m = s.getJSONObject("maneuver")
            val type = m.optString("type")
            if (type == "depart") continue
            val loc = m.getJSONArray("location").let { LatLon(it.getDouble(1), it.getDouble(0)) }
            val idx = nearestIndex(geometry, loc, searchFrom)
            searchFrom = idx
            val turn = osrmTurn(type, m.optString("modifier"))
            steps += NavStep(osrmText(type, m.optString("modifier"), m.optInt("exit", 0), s.optString("name")), turn, idx)
        }
        // la durata del servizio OSM è pensata per bici normali: per una cargo bike carica la allunghiamo un po'
        val duration = (r.getDouble("duration") * 1.15 * 1000).toLong()
        return NavRoute(geometry, r.getDouble("distance"), duration, steps)
    }

    private fun nearestIndex(g: List<LatLon>, p: LatLon, from: Int): Int {
        var best = from; var bd = Double.MAX_VALUE
        for (i in from until g.size) {
            val d = RouteOptimizer.distanceMeters(g[i], p)
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    private fun osrmTurn(type: String, mod: String): Int = when {
        type == "arrive" -> 4
        type == "roundabout" || type == "rotary" || type == "roundabout turn" -> 6
        mod == "uturn" -> -98
        mod == "sharp left" -> -3
        mod == "left" -> -2
        mod == "slight left" -> if (type == "fork") -7 else -1
        mod == "sharp right" -> 3
        mod == "right" -> 2
        mod == "slight right" -> if (type == "fork") 7 else 1
        else -> 0
    }

    private fun osrmText(type: String, mod: String, exit: Int, name: String): String {
        val via = if (name.isNotBlank()) " in $name" else ""
        return when (type) {
            "arrive" -> "Sei arrivato alla fermata"
            "roundabout", "rotary" -> "Alla rotonda prendi l'uscita ${if (exit > 0) "$exit" else ""}".trimEnd() + via
            else -> when (mod) {
                "uturn" -> "Fai inversione$via"
                "sharp left" -> "Svolta decisa a sinistra$via"
                "left" -> "Gira a sinistra$via"
                "slight left" -> "Tieni la sinistra$via"
                "sharp right" -> "Svolta decisa a destra$via"
                "right" -> "Gira a destra$via"
                "slight right" -> "Tieni la destra$via"
                else -> if (name.isNotBlank()) "Prosegui in $name" else "Prosegui dritto"
            }
        }
    }

    private fun http(url: String, postBody: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "CargoGiri/0.1 (consegne in cargo bike, Bologna)")
        if (postBody != null) {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(postBody.toByteArray()) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException("Servizio percorsi non raggiungibile ($code)")
        return text
    }
}
