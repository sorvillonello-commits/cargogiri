package it.cargogiri.geo

/** Percorso reale in bici calcolato da GraphHopper. */
data class BikeRoute(
    val geometry: List<LatLon>,
    val distanceMeters: Double,
    val timeMillis: Long,
    /** tempo di ogni tratto: tratto i = dal punto i al punto i+1 */
    val legTimesMillis: List<Long>,
    val legDistancesMeters: List<Double>
)

object RouteParts {
    /** Spezza [a,b,c,d,e,f] con max 3 in [a,b,c] [c,d,e] [e,f]: ogni tratto riparte dall'ultimo punto. */
    fun <T> chunks(points: List<T>, max: Int): List<List<T>> {
        val size = max.coerceAtLeast(2)
        if (points.size <= size) return listOf(points)
        val out = mutableListOf<List<T>>()
        var start = 0
        while (start < points.size - 1) {
            val end = minOf(start + size, points.size)
            out += points.subList(start, end)
            start = end - 1
        }
        return out
    }

    fun merge(parts: List<BikeRoute>): BikeRoute = BikeRoute(
        geometry = parts.flatMapIndexed { i, p -> if (i == 0) p.geometry else p.geometry.drop(1) },
        distanceMeters = parts.sumOf { it.distanceMeters },
        timeMillis = parts.sumOf { it.timeMillis },
        legTimesMillis = parts.flatMap { it.legTimesMillis },
        legDistancesMeters = parts.flatMap { it.legDistancesMeters }
    )
}
