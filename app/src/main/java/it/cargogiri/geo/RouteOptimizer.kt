package it.cargogiri.geo

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLon(val lat: Double, val lon: Double)

/**
 * Ordina le fermate per fare meno strada: parte dal punto più vicino
 * e poi migliora il percorso scambiando i tratti che si incrociano (2-opt).
 * Funziona sul telefono, senza internet. Le distanze sono in linea d'aria:
 * in città vanno bene per decidere l'ordine.
 */
object RouteOptimizer {

    fun distanceMeters(a: LatLon, b: LatLon): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * r * asin(sqrt(h))
    }

    /** Restituisce gli indici di [points] nell'ordine di consegna. */
    fun order(start: LatLon?, points: List<LatLon>): List<Int> {
        if (points.size <= 1) return points.indices.toList()

        // 1. vicino più vicino
        val remaining = points.indices.toMutableSet()
        val route = mutableListOf<Int>()
        var current = start ?: points[0].also { route += 0; remaining -= 0 }
        while (remaining.isNotEmpty()) {
            val next = remaining.minBy { distanceMeters(current, points[it]) }
            route += next
            remaining -= next
            current = points[next]
        }

        // 2. miglioramento 2-opt (percorso aperto: non si torna al deposito)
        fun cost(r: List<Int>): Double {
            var d = if (start != null) distanceMeters(start, points[r[0]]) else 0.0
            for (i in 0 until r.size - 1) d += distanceMeters(points[r[i]], points[r[i + 1]])
            return d
        }

        var best = route.toList()
        var bestCost = cost(best)
        var improved = true
        var rounds = 0
        while (improved && rounds < 50) {
            improved = false
            rounds++
            for (i in 0 until best.size - 1) {
                for (k in i + 1 until best.size) {
                    val candidate = best.subList(0, i) + best.subList(i, k + 1).reversed() + best.subList(k + 1, best.size)
                    val c = cost(candidate)
                    if (c + 0.5 < bestCost) {
                        best = candidate
                        bestCost = c
                        improved = true
                    }
                }
            }
        }
        return best
    }

    fun totalMeters(start: LatLon?, ordered: List<LatLon>): Double {
        if (ordered.isEmpty()) return 0.0
        var d = if (start != null) distanceMeters(start, ordered[0]) else 0.0
        for (i in 0 until ordered.size - 1) d += distanceMeters(ordered[i], ordered[i + 1])
        return d
    }
}
