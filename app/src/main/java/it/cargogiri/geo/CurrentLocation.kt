package it.cargogiri.geo

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Posizione attuale del telefono, senza servizi Google.
 * Usa una posizione recente se c'è già, altrimenti accende il GPS e aspetta il primo punto buono.
 */
object CurrentLocation {

    fun gpsEnabled(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return runCatching {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    suspend fun get(context: Context, timeoutMs: Long = 20_000): LatLon? {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return null

        // 1) posizione appena nota (meno di 2 minuti, abbastanza precisa)
        val recent = providers
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 2 * 60_000 && it.accuracy < 100 }
            .minByOrNull { it.accuracy }
        if (recent != null) return LatLon(recent.latitude, recent.longitude)

        // 2) chiede una posizione nuova e aspetta il primo punto con precisione sotto i 60 m
        var best: Location? = null
        val fresh = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Location> { cont ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (best == null || location.accuracy < best!!.accuracy) best = location
                        if (location.accuracy <= 60 && cont.isActive) {
                            lm.removeUpdates(this)
                            cont.resume(location)
                        }
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                cont.invokeOnCancellation { lm.removeUpdates(listener) }
                runCatching {
                    providers.forEach { lm.requestLocationUpdates(it, 500L, 0f, listener, Looper.getMainLooper()) }
                }
            }
        }
        // se allo scadere non c'è un punto preciso, usa il migliore ricevuto; altrimenti l'ultimo noto (anche vecchio)
        val loc = fresh ?: best ?: providers
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 30 * 60_000 }
            .maxByOrNull { it.time }
        return loc?.let { LatLon(it.latitude, it.longitude) }
    }
}
