package it.cargogiri.ui

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.cargogiri.GiroViewModel
import it.cargogiri.data.StopStatus
import it.cargogiri.geo.LatLon
import it.cargogiri.geo.NavMath
import it.cargogiri.geo.NavRoute
import it.cargogiri.geo.NavRouter
import it.cargogiri.geo.RouteOptimizer
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.android.style.sources.GeoJsonSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val NAV_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private val NavGreen = Color(0xFF1B5E20)

/**
 * Navigazione in bici dentro l'app, verso una fermata.
 * La mappa segue la tua posizione, il percorso è disegnato sulla strada e in alto c'è la prossima svolta.
 * Se esci dal percorso lo ricalcola da solo. Con "Consegnato" passa alla fermata successiva.
 */
@SuppressLint("MissingPermission")
@Composable
fun NavScreen(vm: GiroViewModel, stopId: String, onChangeStop: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val stops by vm.stops.collectAsStateWithLifecycle()
    val stop = stops.firstOrNull { it.id == stopId }
    val number = stops.indexOfFirst { it.id == stopId } + 1

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var here by remember { mutableStateOf<LatLon?>(null) }
    var route by remember(stopId) { mutableStateOf<NavRoute?>(null) }
    var loading by remember(stopId) { mutableStateOf(false) }
    var error by remember(stopId) { mutableStateOf<String?>(null) }
    var offCount by remember(stopId) { mutableStateOf(0) }
    var lastRouteAt by remember(stopId) { mutableStateOf(0L) }
    var following by remember { mutableStateOf(true) }
    var voice by remember { mutableStateOf(true) }
    val spoken = remember(stopId) { mutableSetOf<String>() }

    val router = remember { NavRouter(vm.settings.ghUrl, vm.settings.ghKey, vm.settings.ghProfile) }

    // ---- voce ----
    val tts: TextToSpeech = remember {
        val holder = arrayOfNulls<TextToSpeech>(1)
        TextToSpeech(context) { ok -> if (ok == TextToSpeech.SUCCESS) holder[0]?.language = Locale.ITALIAN }
            .also { holder[0] = it }
    }
    fun say(key: String, text: String) {
        if (!voice || !spoken.add(key)) return
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, key)
    }

    // ---- mappa ----
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(Bundle()) }
    }

    // schermo sempre acceso durante la navigazione, mappa che segue il ciclo di vita
    DisposableEffect(lifecycleOwner) {
        val window = (context as? ComponentActivity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { map?.locationComponent?.isLocationComponentEnabled = false }
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
            tts.stop(); tts.shutdown()
        }
    }

    LaunchedEffect(Unit) {
        mapView.getMapAsync { m ->
            map = m
            m.cameraPosition = CameraPosition.Builder()
                .target(LatLng(stop?.lat ?: vm.settings.centerLat, stop?.lon ?: vm.settings.centerLon)).zoom(15.0).build()
            m.uiSettings.isCompassEnabled = true
            m.setStyle(Style.Builder().fromUri(NAV_STYLE)) { st ->
                st.addSource(GeoJsonSource("nav-percorso"))
                st.addSource(GeoJsonSource("nav-meta"))
                st.addLayer(
                    LineLayer("nav-bordo", "nav-percorso").withProperties(
                        PropertyFactory.lineColor("#FFFFFF"), PropertyFactory.lineWidth(11f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                    )
                )
                st.addLayer(
                    LineLayer("nav-linea", "nav-percorso").withProperties(
                        PropertyFactory.lineColor("#2E7D32"), PropertyFactory.lineWidth(7f),
                        PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                    )
                )
                st.addLayer(
                    CircleLayer("nav-meta-cerchio", "nav-meta").withProperties(
                        PropertyFactory.circleRadius(11f), PropertyFactory.circleColor("#D32F2F"),
                        PropertyFactory.circleStrokeColor("#FFFFFF"), PropertyFactory.circleStrokeWidth(3f)
                    )
                )
                runCatching {
                    val lc = m.locationComponent
                    lc.activateLocationComponent(
                        LocationComponentActivationOptions.builder(context, st).useDefaultLocationEngine(false).build()
                    )
                    lc.isLocationComponentEnabled = true
                    lc.renderMode = RenderMode.GPS
                    lc.cameraMode = CameraMode.TRACKING_GPS
                    lc.zoomWhileTracking(17.0)
                    lc.tiltWhileTracking(40.0)
                    lc.addOnCameraTrackingChangedListener(object : org.maplibre.android.location.OnCameraTrackingChangedListener {
                        override fun onCameraTrackingDismissed() { following = false }
                        override fun onCameraTrackingChanged(currentMode: Int) {}
                    })
                }
                style = st
            }
        }
    }

    // ---- GPS (senza servizi Google) ----
    DisposableEffect(Unit) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                // il GPS vero ha la precedenza sulla posizione da rete
                if (location.provider == LocationManager.NETWORK_PROVIDER && here != null && location.accuracy > 40) return
                here = LatLon(location.latitude, location.longitude)
                runCatching { map?.locationComponent?.forceLocationUpdate(location) }
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        runCatching {
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .filter { lm.isProviderEnabled(it) }
                .forEach { p ->
                    lm.getLastKnownLocation(p)?.let { listener.onLocationChanged(it) }
                    lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
                }
        }.onFailure { error = "Attiva la posizione (GPS) del telefono" }
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) error = "Attiva la posizione (GPS) del telefono"
        onDispose { lm.removeUpdates(listener) }
    }

    fun requestRoute(from: LatLon) {
        val s = stop ?: return
        if (!s.hasPosition || loading) return
        loading = true
        lastRouteAt = System.currentTimeMillis()
        scope.launch {
            router.route(from, LatLon(s.lat!!, s.lon!!))
                .onSuccess { route = it; error = null; offCount = 0 }
                .onFailure { if (route == null) error = it.message ?: "Percorso non disponibile" }
            loading = false
        }
    }

    // primo percorso appena si conosce la posizione
    LaunchedEffect(stopId, here != null) {
        val h = here ?: return@LaunchedEffect
        if (route == null) requestRoute(h)
    }

    // avanzamento: fuori percorso? arrivato? annunci a voce
    val progress = remember(route, here) { val r = route; val h = here; if (r != null && h != null) NavMath.progress(r, h) else null }
    val next = remember(route, progress) { val r = route; val p = progress; if (r != null && p != null) NavMath.nextStep(r, p.along) else null }
    val distToStop = if (stop?.hasPosition == true && here != null) RouteOptimizer.distanceMeters(here!!, LatLon(stop.lat!!, stop.lon!!)) else null
    val remaining = route?.let { r -> progress?.let { (r.cumulative.lastOrNull() ?: 0.0) - it.along } }
    val arrived = (distToStop != null && distToStop < 30) || (remaining != null && remaining < 20)

    LaunchedEffect(progress) {
        val p = progress ?: return@LaunchedEffect
        val h = here ?: return@LaunchedEffect
        if (p.offRoute > 40) offCount++ else offCount = 0
        if (offCount >= 3 && !arrived && System.currentTimeMillis() - lastRouteAt > 10_000) {
            say("ricalcolo-${lastRouteAt}", "Ricalcolo il percorso")
            requestRoute(h)
        }
    }
    LaunchedEffect(next, arrived) {
        if (arrived) { say("arrivo", "Sei arrivato. ${stop?.address ?: ""}"); return@LaunchedEffect }
        val (step, d) = next ?: return@LaunchedEffect
        val k = "${route.hashCode()}-${step.geomIndex}"
        when {
            d < 35 -> say("$k-ora", step.text)
            d < 160 -> say("$k-pre", "Tra ${roundMeters(d)} metri, ${step.text}")
        }
    }

    // disegna percorso e meta
    LaunchedEffect(style, route, stop?.lat, stop?.lon) {
        val st = style ?: return@LaunchedEffect
        val r = route
        st.getSourceAs<GeoJsonSource>("nav-percorso")?.setGeoJson(
            if (r != null && r.geometry.size >= 2)
                FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(r.geometry.map { Point.fromLngLat(it.lon, it.lat) })))
            else FeatureCollection.fromFeatures(emptyList())
        )
        st.getSourceAs<GeoJsonSource>("nav-meta")?.setGeoJson(
            if (stop?.hasPosition == true) FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(stop.lon!!, stop.lat!!)))
            else FeatureCollection.fromFeatures(emptyList())
        )
    }

    fun goNext(markAs: StopStatus) {
        vm.setStatus(stopId, markAs)
        val nextStop = vm.stops.value.firstOrNull { it.id != stopId && it.status == StopStatus.DA_CONSEGNARE && it.hasPosition }
        if (nextStop != null) {
            following = true
            map?.locationComponent?.cameraMode = CameraMode.TRACKING_GPS
            onChangeStop(nextStop.id)
        } else {
            say("fine", "Giro finito, complimenti!")
            onClose()
        }
    }

    // ---------------- interfaccia ----------------
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // banner in alto: prossima svolta
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().safeDrawingPadding().padding(10.dp)) {
            val bannerText: String
            val bannerSub: String?
            val arrow: String
            when {
                stop == null -> { arrow = "✓"; bannerText = "Fermata non più nel giro"; bannerSub = null }
                !stop.hasPosition -> { arrow = "!"; bannerText = "Posizione dell'indirizzo non trovata"; bannerSub = "Torna alla lista e correggi l'indirizzo" }
                arrived -> { arrow = "🏁"; bannerText = "Sei arrivato"; bannerSub = stop.address }
                error != null && route == null -> { arrow = "!"; bannerText = error!!; bannerSub = null }
                here == null -> { arrow = "⌖"; bannerText = "Cerco la tua posizione…"; bannerSub = "Assicurati che il GPS sia attivo" }
                route == null || loading && route == null -> { arrow = "…"; bannerText = "Calcolo il percorso in bici…"; bannerSub = null }
                next != null -> { arrow = turnArrow(next.first.turn); bannerText = next.first.text; bannerSub = "tra ${formatMeters(next.second)}" }
                else -> { arrow = "⬆"; bannerText = "Prosegui verso la fermata"; bannerSub = null }
            }
            Row(
                Modifier.fillMaxWidth().background(NavGreen, RoundedCornerShape(16.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(arrow, color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    bannerSub?.let { Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                    Text(bannerText, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onClose) { Text("✕ Esci") }
                FilledTonalButton(onClick = { voice = !voice; if (!voice) tts.stop() }) { Text(if (voice) "🔊 Voce" else "🔇 Muto") }
                if (!following) FilledTonalButton(onClick = {
                    following = true
                    map?.locationComponent?.cameraMode = CameraMode.TRACKING_GPS
                    map?.locationComponent?.zoomWhileTracking(17.0)
                }) { Text("⌖ Centra") }
            }
        }

        // scheda in basso: fermata, km, arrivo, consegna
        if (stop != null) {
            Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(10.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumberBadge(number, stop.carrier)
                        Spacer(Modifier.width(8.dp))
                        CarrierChip(stop.carrier)
                        stop.sortCode?.let { Text("  $it", fontWeight = FontWeight.Bold) }
                    }
                    Text(stop.address, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    stop.extra?.let { Text(it) }
                    val r = route
                    if (r != null && remaining != null && !arrived) {
                        val millis = (r.durationMillis * (remaining / r.distanceMeters.coerceAtLeast(1.0))).toLong()
                        Text(
                            "${formatMeters(remaining)} · ${(millis / 60_000).coerceAtLeast(1)} min · arrivo ${SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(System.currentTimeMillis() + millis))}",
                            fontWeight = FontWeight.Bold, color = NavGreen
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { goNext(StopStatus.CONSEGNATO) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = NavGreen)
                        ) { Text("✓ Consegnato") }
                        OutlinedButton(onClick = { goNext(StopStatus.NON_CONSEGNATO) }, modifier = Modifier.weight(1f)) { Text("Non consegnato") }
                    }
                }
            }
        }
    }
}

private fun roundMeters(d: Double): Int = when {
    d < 50 -> ((d / 10).toInt() * 10).coerceAtLeast(10)
    else -> (d / 50).toInt() * 50
}

private fun formatMeters(d: Double): String =
    if (d >= 1000) "%.1f km".format(Locale.ITALY, d / 1000) else "${roundMeters(d)} m"

private fun turnArrow(turn: Int): String = when (turn) {
    -3, -2 -> "⬅"
    -1, -7 -> "↖"
    1, 7 -> "↗"
    2, 3 -> "➡"
    4 -> "🏁"
    6 -> "⟳"
    -98 -> "↶"
    else -> "⬆"
}
