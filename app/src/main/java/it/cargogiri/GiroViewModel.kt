package it.cargogiri

import android.app.Application
import android.net.Uri
import it.cargogiri.data.ImportedParcel
import it.cargogiri.data.ParcelImport
import it.cargogiri.data.Stop
import it.cargogiri.parser.Carrier

import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.cargogiri.data.AppSettings
import it.cargogiri.data.GeoStatus
import it.cargogiri.data.StopStatus
import it.cargogiri.data.StopStore
import it.cargogiri.geo.AddressGeocoder
import it.cargogiri.geo.BikeRoute
import it.cargogiri.geo.GraphHopperClient
import it.cargogiri.geo.LatLon
import it.cargogiri.geo.RouteOptimizer
import it.cargogiri.parser.ParsedLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

class GiroViewModel(app: Application) : AndroidViewModel(app) {

    val settings = AppSettings(app)
    private val store = StopStore(app)
    private val geocoder = AddressGeocoder()
    private val geoSlots = Semaphore(2)
    private val saveLock = Mutex()

    private val _stops = MutableStateFlow(store.load().sortedBy { it.order })
    val stops: StateFlow<List<Stop>> = _stops.asStateFlow()

    /** Percorso reale in bici (GraphHopper) e orario stimato di arrivo per fermata. */
    data class RouteInfo(
        val route: BikeRoute,
        val etaByStopId: Map<String, Long>,
        val stopIds: List<String>,
        val computedAt: Long
    )

    private val _route = MutableStateFlow<RouteInfo?>(null)
    val route: StateFlow<RouteInfo?> = _route.asStateFlow()

    private val _routing = MutableStateFlow(false)
    val routing: StateFlow<Boolean> = _routing.asStateFlow()

    private var lastStart: LatLon? = null
    /** Punto di partenza dell'ultimo giro ottimizzato (la tua posizione o il centro città). */
    val startPoint: LatLon? get() = lastStart

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        // riprende le ricerche rimaste in sospeso (es. app chiusa senza rete)
        _stops.value.filter { it.geo == GeoStatus.IN_ATTESA }.forEach { geocode(it.id) }
    }

    // ---------------- importazione da file (export iMile / giro inviato) ----------------
    private val _pendingImport = MutableStateFlow<List<ImportedParcel>?>(null)
    val pendingImport: StateFlow<List<ImportedParcel>?> = _pendingImport.asStateFlow()

    fun openImport(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)!!.use { ParcelImport.read(it) }
            }.onSuccess { list ->
                if (list.isEmpty()) _message.value = "Nel file non ci sono pacchi"
                else _pendingImport.value = list
            }.onFailure { _message.value = it.message ?: "File non leggibile" }
        }
    }

    fun dismissImport() { _pendingImport.value = null }

    /** Aggiunge i pacchi al giro (senza doppioni) e cerca le coordinate. */
    fun importParcels(list: List<ImportedParcel>) {
        val known = knownTracking()
        val fresh = list.filter { it.waybill !in known }.distinctBy { it.waybill }
        val start = _stops.value.size
        val newStops = fresh.mapIndexed { i, p ->
            Stop(
                carrier = Carrier.IMILE, trackingId = p.waybill, recipient = null,
                street = p.street, houseNumber = p.houseNumber, cap = p.cap, city = p.city ?: settings.city,
                extra = p.extra, sortCode = p.waybill.takeLast(4), order = start + i
            )
        }
        mutate { it + newStops }
        newStops.forEach { geocode(it.id) }
        _pendingImport.value = null
        val dup = list.size - fresh.size
        _message.value = "Caricati ${fresh.size} pacchi" + (if (dup > 0) " ($dup già presenti)" else "") +
            ". Cerco le posizioni, poi premi Ottimizza."
    }

    fun knownTracking(): Set<String> = _stops.value.mapNotNull { it.trackingId }.toSet()

    sealed interface AddResult {
        data class Added(val number: Int) : AddResult
        data class Duplicate(val number: Int) : AddResult
    }

    fun addParsed(p: ParsedLabel): AddResult {
        val existing = _stops.value.indexOfFirst { p.trackingId != null && it.trackingId == p.trackingId }
        if (existing >= 0) return AddResult.Duplicate(existing + 1)
        val stop = Stop.from(p, order = _stops.value.size)
        mutate { it + stop }
        geocode(stop.id)
        return AddResult.Added(_stops.value.size)
    }

    fun addManual(street: String, number: String, cap: String, city: String, extra: String, carrier: Carrier) {
        val stop = Stop(
            carrier = carrier, trackingId = null, recipient = null,
            street = street.trim().ifBlank { null }, houseNumber = number.trim().ifBlank { null },
            cap = cap.trim().ifBlank { null }, city = city.trim().ifBlank { settings.city },
            extra = extra.trim().ifBlank { null }, sortCode = null, order = _stops.value.size
        )
        mutate { it + stop }
        geocode(stop.id)
    }

    fun update(updated: Stop) {
        val old = _stops.value.firstOrNull { it.id == updated.id } ?: return
        val addressChanged = old.geocodeQuery != updated.geocodeQuery
        val s = if (addressChanged) updated.copy(geo = GeoStatus.IN_ATTESA, lat = null, lon = null, needsReview = false)
        else updated.copy(needsReview = false)
        mutate { list -> list.map { if (it.id == s.id) s else it } }
        if (addressChanged) geocode(s.id)
    }

    fun setStatus(id: String, status: StopStatus) =
        mutate { list -> list.map { if (it.id == id) it.copy(status = status) else it } }

    fun remove(id: String) = mutate { list -> list.filterNot { it.id == id }.mapIndexed { i, s -> s.copy(order = i) } }

    fun clearAll() {
        _route.value = null
        mutate { emptyList() }
    }

    /** Il percorso calcolato non corrisponde più alle fermate da consegnare (aggiunte, spostate, consegnate). */
    fun isRouteStale(info: RouteInfo?, stops: List<Stop>): Boolean {
        if (info == null) return false
        val current = stops.filter { it.status == StopStatus.DA_CONSEGNARE && it.hasPosition }.map { it.id }
        return current != info.stopIds
    }

    fun move(id: String, delta: Int) = mutate { list ->
        val i = list.indexOfFirst { it.id == id }
        val j = (i + delta).coerceIn(0, list.size - 1)
        if (i < 0 || i == j) list else list.toMutableList().apply { add(j, removeAt(i)) }.mapIndexed { k, s -> s.copy(order = k) }
    }

    fun retryGeocode(id: String) {
        mutate { list -> list.map { if (it.id == id) it.copy(geo = GeoStatus.IN_ATTESA) else it } }
        geocode(id)
    }

    /** Riordina le fermate da consegnare per il percorso più corto. */
    fun optimize(start: LatLon?) {
        val list = _stops.value
        val done = list.filter { it.status != StopStatus.DA_CONSEGNARE }
        val todo = list.filter { it.status == StopStatus.DA_CONSEGNARE }
        val withPos = todo.filter { it.hasPosition }
        val noPos = todo.filterNot { it.hasPosition }
        val origin = start ?: LatLon(settings.centerLat, settings.centerLon)
        val idx = RouteOptimizer.order(origin, withPos.map { LatLon(it.lat!!, it.lon!!) })
        val ordered = idx.map { withPos[it] }
        val km = RouteOptimizer.totalMeters(origin, ordered.map { LatLon(it.lat!!, it.lon!!) }) / 1000.0
        mutate { (done + ordered + noPos).mapIndexed { i, s -> s.copy(order = i) } }
        lastStart = origin
        if (settings.ghEnabled) {
            computeBikeRoute(origin)
        } else {
            _route.value = null
            _message.value = buildString {
                append("Giro ottimizzato: circa %.1f km in linea d'aria".format(km))
                if (noPos.isNotEmpty()) append(" · ${noPos.size} senza posizione in fondo")
            }
        }
    }

    /**
     * Chiede a GraphHopper il percorso reale in bici nell'ordine attuale delle fermate
     * (strade percorribili, sensi unici, ciclabili) e calcola gli orari di arrivo.
     */
    fun computeBikeRoute(start: LatLon? = lastStart) {
        if (!settings.ghEnabled) { _message.value = "Imposta GraphHopper nelle impostazioni"; return }
        val todo = _stops.value.filter { it.status == StopStatus.DA_CONSEGNARE && it.hasPosition }
        val origin = start ?: LatLon(settings.centerLat, settings.centerLon)
        if (todo.isEmpty()) { _route.value = null; return }

        val client = GraphHopperClient(settings.ghUrl, settings.ghKey, settings.ghProfile, settings.ghMaxPoints)
        val points = listOf(origin) + todo.map { LatLon(it.lat!!, it.lon!!) }
        _routing.value = true
        viewModelScope.launch {
            client.route(points)
                .onSuccess { r ->
                    val service = settings.serviceMinutes * 60_000L
                    var t = System.currentTimeMillis()
                    val eta = LinkedHashMap<String, Long>()
                    todo.forEachIndexed { i, s ->
                        t += r.legTimesMillis.getOrElse(i) { 0L }
                        eta[s.id] = t
                        t += service
                    }
                    _route.value = RouteInfo(r, eta, todo.map { it.id }, System.currentTimeMillis())
                    _message.value = "Percorso in bici: %.1f km · %d min di strada · fine giro circa %s".format(
                        r.distanceMeters / 1000.0, r.timeMillis / 60_000, clock(t - service)
                    )
                }
                .onFailure { e ->
                    _route.value = null
                    _message.value = "Percorso GraphHopper non calcolato: ${e.message ?: "rete non disponibile"}"
                }
            _routing.value = false
        }
    }

    private fun clock(millis: Long): String =
        java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(java.util.Date(millis))

    fun consumeMessage() { _message.value = null }

    private fun geocode(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            geoSlots.withPermit {
                val s = _stops.value.firstOrNull { it.id == id } ?: return@withPermit
                val r = geocoder.geocode(s.street, s.houseNumber, s.cap, s.city ?: settings.city, settings.centerLat, settings.centerLon)
                mutate { list ->
                    list.map {
                        if (it.id != id) it
                        else if (r == null) it.copy(geo = GeoStatus.NON_TROVATO)
                        else it.copy(lat = r.lat, lon = r.lon, geo = if (r.exact) GeoStatus.TROVATO else GeoStatus.APPROSSIMATO)
                    }
                }
            }
        }
    }

    private fun mutate(block: (List<Stop>) -> List<Stop>) {
        _stops.update(block)
        viewModelScope.launch(Dispatchers.IO) {
            saveLock.withLock { store.save(_stops.value) } // salva sempre l'ultima versione
        }
    }
}
