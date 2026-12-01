package it.cargogiri.ui

import android.os.Bundle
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
import androidx.compose.material3.Button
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import it.cargogiri.data.Stop
import it.cargogiri.data.StopStatus
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Stile mappa OpenStreetMap gratuito e senza chiave (OpenFreeMap). */
private const val MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"

@Composable
fun MapScreen(vm: GiroViewModel, onBack: () -> Unit, onNavigate: (Stop) -> Unit) {
    val stops by vm.stops.collectAsStateWithLifecycle()
    val route by vm.route.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var fitted by remember { mutableStateOf(false) }

    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(Bundle()) }
    }

    // il ciclo di vita della mappa segue quello della schermata
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer) // riceve subito START e RESUME
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    LaunchedEffect(Unit) {
        mapView.getMapAsync { m ->
            map = m
            m.cameraPosition = org.maplibre.android.camera.CameraPosition.Builder()
                .target(LatLng(vm.settings.centerLat, vm.settings.centerLon)).zoom(13.0).build()
            m.setStyle(Style.Builder().fromUri(MAP_STYLE)) { st ->
                st.addSource(GeoJsonSource("percorso"))
                st.addSource(GeoJsonSource("fermate"))
                st.addSource(GeoJsonSource("partenza"))
                st.addLayer(
                    LineLayer("percorso-linea", "percorso").withProperties(
                        PropertyFactory.lineColor("#1B5E20"),
                        PropertyFactory.lineWidth(3f),
                        PropertyFactory.lineOpacity(0.6f),
                        PropertyFactory.lineDasharray(arrayOf(2f, 1.5f))
                    )
                )
                st.addLayer(
                    CircleLayer("partenza-cerchio", "partenza").withProperties(
                        PropertyFactory.circleRadius(9f),
                        PropertyFactory.circleColor("#1E88E5"),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(3f)
                    )
                )
                st.addLayer(
                    CircleLayer("fermate-cerchio", "fermate").withProperties(
                        PropertyFactory.circleRadius(14f),
                        PropertyFactory.circleColor(Expression.toColor(Expression.get("colore"))),
                        PropertyFactory.circleStrokeColor("#FFFFFF"),
                        PropertyFactory.circleStrokeWidth(2f)
                    )
                )
                st.addLayer(
                    SymbolLayer("fermate-numero", "fermate").withProperties(
                        PropertyFactory.textField(Expression.get("n")),
                        PropertyFactory.textSize(13f),
                        PropertyFactory.textColor(Expression.toColor(Expression.get("testo"))),
                        PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                        PropertyFactory.textAllowOverlap(true),
                        PropertyFactory.textIgnorePlacement(true)
                    )
                )
                style = st
            }
            m.addOnMapClickListener { point ->
                val screen = m.projection.toScreenLocation(point)
                val hit = m.queryRenderedFeatures(screen, "fermate-cerchio").firstOrNull()
                selectedId = hit?.getStringProperty("id")
                hit != null
            }
        }
    }

    // aggiorna punti e percorso quando cambiano le fermate
    LaunchedEffect(style, stops, route) {
        val st = style ?: return@LaunchedEffect
        val features = stops.mapIndexedNotNull { i, s ->
            if (!s.hasPosition) return@mapIndexedNotNull null
            Feature.fromGeometry(Point.fromLngLat(s.lon!!, s.lat!!)).apply {
                addStringProperty("id", s.id)
                addStringProperty("n", "${i + 1}")
                val done = s.status != StopStatus.DA_CONSEGNARE
                addStringProperty("colore", if (done) "#BDBDBD" else hex(s.carrier.colorHex))
                addStringProperty("testo", if (done || s.carrier.name == "INPOST") "#000000" else "#FFFFFF")
            }
        }
        st.getSourceAs<GeoJsonSource>("fermate")?.setGeoJson(FeatureCollection.fromFeatures(features))
        // pallino blu: da dove parte il giro
        st.getSourceAs<GeoJsonSource>("partenza")?.setGeoJson(
            vm.startPoint?.let { FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat))) }
                ?: FeatureCollection.fromFeatures(emptyList())
        )

        val todo = stops.filter { it.hasPosition && it.status == StopStatus.DA_CONSEGNARE }
        val bike = route?.takeIf { !vm.isRouteStale(it, stops) }?.route
        // con GraphHopper: il percorso vero sulle strade; senza: linee dritte tra le fermate
        val line = when {
            bike != null && bike.geometry.size >= 2 -> LineString.fromLngLats(bike.geometry.map { Point.fromLngLat(it.lon, it.lat) })
            todo.isNotEmpty() && (todo.size >= 2 || vm.startPoint != null) -> LineString.fromLngLats(
                listOfNotNull(vm.startPoint?.let { Point.fromLngLat(it.lon, it.lat) }) + todo.map { Point.fromLngLat(it.lon!!, it.lat!!) }
            )
            else -> null
        }
        st.getLayerAs<LineLayer>("percorso-linea")?.setProperties(
            if (bike != null) PropertyFactory.lineDasharray(arrayOf(1f, 0f)) else PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
            PropertyFactory.lineWidth(if (bike != null) 5f else 3f),
            PropertyFactory.lineOpacity(if (bike != null) 0.85f else 0.6f)
        )
        st.getSourceAs<GeoJsonSource>("percorso")?.setGeoJson(
            if (line != null) FeatureCollection.fromFeature(Feature.fromGeometry(line)) else FeatureCollection.fromFeatures(emptyList())
        )

        val m = map
        val pts = stops.filter { it.hasPosition }.map { LatLng(it.lat!!, it.lon!!) }
        if (m != null && !fitted && pts.isNotEmpty()) {
            fitted = true
            if (pts.size == 1) m.moveCamera(CameraUpdateFactory.newLatLngZoom(pts[0], 16.0))
            else m.moveCamera(CameraUpdateFactory.newLatLngBounds(LatLngBounds.Builder().includes(pts).build(), 80))
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        Row(Modifier.safeDrawingPadding().padding(12.dp)) {
            FilledTonalButton(onClick = onBack) { Text("← Lista") }
            Spacer(Modifier.width(8.dp))
            val missing = stops.count { !it.hasPosition }
            if (missing > 0) FilledTonalButton(onClick = onBack) { Text("$missing senza posizione") }
        }

        // avvia la navigazione dalla prima fermata ancora da consegnare
        val first = stops.firstOrNull { it.status == StopStatus.DA_CONSEGNARE && it.hasPosition }
        if (selectedId == null && first != null) {
            Button(
                onClick = { onNavigate(first) },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(16.dp)
            ) { Text("▶ Inizia il giro (${stops.indexOf(first) + 1}. ${first.address})", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        }

        val sel: Stop? = stops.firstOrNull { it.id == selectedId }
        if (sel != null) {
            val n = stops.indexOf(sel) + 1
            Card(Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(12.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NumberBadge(n, sel.carrier)
                        Spacer(Modifier.width(8.dp))
                        CarrierChip(sel.carrier)
                        sel.sortCode?.let { Text("  $it", fontWeight = FontWeight.Bold) }
                    }
                    Text(sel.address, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    sel.extra?.let { Text(it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { selectedId = null; onNavigate(sel) }) { Text("Naviga") }
                        OutlinedButton(onClick = { vm.setStatus(sel.id, StopStatus.CONSEGNATO); selectedId = null }) { Text("Consegnato") }
                        OutlinedButton(onClick = { selectedId = null }) { Text("Chiudi") }
                    }
                }
            }
        }
    }
}

private fun hex(argb: Long): String = "#%06X".format(argb and 0xFFFFFF)
