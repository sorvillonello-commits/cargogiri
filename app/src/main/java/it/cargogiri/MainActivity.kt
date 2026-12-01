package it.cargogiri

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.cargogiri.geo.CurrentLocation
import it.cargogiri.geo.LatLon
import kotlinx.coroutines.launch
import it.cargogiri.parser.LabelParser
import it.cargogiri.parser.OcrLine
import it.cargogiri.ui.ImportDialog
import it.cargogiri.ui.IntroScreen
import it.cargogiri.ui.MapScreen
import it.cargogiri.ui.NavScreen
import it.cargogiri.ui.ScanScreen
import it.cargogiri.ui.StopsScreen

private enum class Screen { LISTA, SCANSIONE, MAPPA, NAVIGAZIONE }

class MainActivity : ComponentActivity() {

    private val vm: GiroViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleShare(intent)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF1B5E20),
                    secondary = Color(0xFFFFC107),
                    primaryContainer = Color(0xFFC8E6C9)
                )
            ) {
                // Logo Pandoli all'apertura (non quando si ruota lo schermo o si condivide un testo)
                var intro by rememberSaveable { mutableStateOf(savedInstanceState == null && intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_VIEW) }
                if (intro) IntroScreen(onFine = { intro = false }) else App(vm)
            }
        }
        window.setBackgroundDrawableResource(android.R.color.white)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /**
     * File aperto o condiviso (export iMile, giro inviato da un collega): apre l'importazione.
     * Testo condiviso da un'altra app (es. un indirizzo da WhatsApp): diventa una fermata.
     */
    @Suppress("DEPRECATION")
    private fun handleShare(intent: Intent?) {
        val fileUri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (fileUri != null) { vm.openImport(fileUri); return }
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val lines = text.lines().filter { it.isNotBlank() }.mapIndexed { i, l -> OcrLine.rect(l, 0, i * 20, 400, i * 20 + 16) }
        val parsed = LabelParser.parse(lines, emptyList(), vm.settings.capPrefixes, vm.settings.city)
        if (parsed.street != null || parsed.cap != null) vm.addParsed(parsed)
    }
}

@Composable
private fun App(vm: GiroViewModel) {
    val context = LocalContext.current
    var screen by remember { mutableStateOf(Screen.LISTA) }
    var showSettings by remember { mutableStateOf(false) }
    var navStopId by remember { mutableStateOf<String?>(null) }
    var pendingNav by remember { mutableStateOf<String?>(null) }

    val navPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val id = pendingNav
        pendingNav = null
        if (ok && id != null) { navStopId = id; screen = Screen.NAVIGAZIONE }
        else if (!ok) Toast.makeText(context, "Per navigare serve il permesso della posizione", Toast.LENGTH_LONG).show()
    }
    val startNav: (it.cargogiri.data.Stop) -> Unit = { s ->
        when {
            !s.hasPosition -> Toast.makeText(context, "Posizione non trovata: correggi l'indirizzo", Toast.LENGTH_LONG).show()
            granted(context, Manifest.permission.ACCESS_FINE_LOCATION) -> { navStopId = s.id; screen = Screen.NAVIGAZIONE }
            else -> { pendingNav = s.id; navPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION) }
        }
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) screen = Screen.SCANSIONE
    }
    val scope = rememberCoroutineScope()
    var locating by remember { mutableStateOf(false) }

    /** Ottimizza partendo da dove sei adesso: accende il GPS e aspetta la posizione. */
    fun optimizeFromHere() {
        if (!CurrentLocation.gpsEnabled(context)) {
            Toast.makeText(context, "Accendi la posizione (GPS) e premi di nuovo Ottimizza", Toast.LENGTH_LONG).show()
            runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            return
        }
        locating = true
        scope.launch {
            val here = CurrentLocation.get(context)
            locating = false
            if (here == null) {
                Toast.makeText(context, "Non trovo la tua posizione: parto dal centro città", Toast.LENGTH_LONG).show()
            }
            vm.optimize(here)
            screen = Screen.MAPPA
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) optimizeFromHere()
        else {
            Toast.makeText(context, "Senza permesso della posizione parto dal centro città", Toast.LENGTH_LONG).show()
            vm.optimize(null); screen = Screen.MAPPA
        }
    }

    BackHandler(enabled = screen != Screen.LISTA) { screen = Screen.LISTA }

    when (screen) {
        Screen.LISTA -> StopsScreen(
            vm,
            onScan = {
                if (granted(context, Manifest.permission.CAMERA)) screen = Screen.SCANSIONE
                else cameraPermission.launch(Manifest.permission.CAMERA)
            },
            onMap = { screen = Screen.MAPPA },
            onSettings = { showSettings = true },
            onOptimize = {
                when {
                    !vm.settings.startFromGps -> { vm.optimize(null); screen = Screen.MAPPA }
                    granted(context, Manifest.permission.ACCESS_FINE_LOCATION) -> optimizeFromHere()
                    else -> locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            },
            onNavigate = startNav
        )
        Screen.SCANSIONE -> ScanScreen(vm, onClose = { screen = Screen.LISTA })
        Screen.MAPPA -> MapScreen(vm, onBack = { screen = Screen.LISTA }, onNavigate = startNav)
        Screen.NAVIGAZIONE -> navStopId?.let { id ->
            NavScreen(vm, id, onChangeStop = { navStopId = it }, onClose = { screen = Screen.MAPPA })
        }
    }

    if (showSettings) SettingsDialog(vm) { showSettings = false }

    val pendingImport by vm.pendingImport.collectAsStateWithLifecycle()
    pendingImport?.let { parcels ->
        ImportDialog(
            parcels = parcels,
            onLoad = { vm.importParcels(it); screen = Screen.LISTA },
            onDismiss = { vm.dismissImport() }
        )
    }

    if (locating) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text("Cerco la tua posizione…") },
            text = { Text("Un attimo: il giro partirà da dove sei adesso. All'aperto il GPS è più veloce.") }
        )
    }
}

@Composable
private fun SettingsDialog(vm: GiroViewModel, onClose: () -> Unit) {
    val s = vm.settings
    var caps by remember { mutableStateOf(s.capPrefixes.joinToString(", ")) }
    var city by remember { mutableStateOf(s.city) }
    var autoAdd by remember { mutableStateOf(s.autoAdd) }
    var gps by remember { mutableStateOf(s.startFromGps) }
    var ghUrl by remember { mutableStateOf(s.ghUrl) }
    var ghKey by remember { mutableStateOf(s.ghKey) }
    var ghProfile by remember { mutableStateOf(s.ghProfile) }
    var service by remember { mutableStateOf(s.serviceMinutes.toString()) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Impostazioni") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(caps, { caps = it }, label = { Text("Inizio CAP della tua zona (es. 401)") }, singleLine = true)
                OutlinedTextField(city, { city = it }, label = { Text("Città") }, singleLine = true)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Aggiungi subito se l'etichetta è chiara", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Switch(autoAdd, { autoAdd = it })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ottimizza partendo dalla mia posizione", Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Switch(gps, { gps = it })
                }
                Text("Percorsi in bici con GraphHopper", fontWeight = FontWeight.Bold)
                Text(
                    "Server proprio: http://indirizzo:8989 con profilo cargo_bike. " +
                        "Servizio online: https://graphhopper.com/api/1 con chiave e profilo bike. Vuoto = spento.",
                    fontSize = 12.sp
                )
                OutlinedTextField(ghUrl, { ghUrl = it }, label = { Text("Indirizzo GraphHopper") }, singleLine = true)
                OutlinedTextField(ghKey, { ghKey = it }, label = { Text("Chiave (solo servizio online)") }, singleLine = true)
                OutlinedTextField(ghProfile, { ghProfile = it }, label = { Text("Profilo") }, singleLine = true)
                OutlinedTextField(
                    service, { service = it.filter { c -> c.isDigit() }.take(2) },
                    label = { Text("Minuti per ogni consegna") }, singleLine = true
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                s.capPrefixes = caps.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                s.city = city.trim().ifBlank { "Bologna" }
                s.autoAdd = autoAdd
                s.startFromGps = gps
                s.ghUrl = ghUrl
                s.ghKey = ghKey
                s.ghProfile = ghProfile
                s.serviceMinutes = service.toIntOrNull() ?: 3
                onClose()
            }) { Text("Salva") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Annulla") } }
    )
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

/** Ultima posizione nota del telefono (senza servizi Google). */
private fun lastLocation(context: Context): LatLon? {
    if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION) &&
        !granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)
    ) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return try {
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 30 * 60 * 1000 } // al massimo di 30 minuti fa
            .maxByOrNull { it.time }
            ?.let { LatLon(it.latitude, it.longitude) }
    } catch (e: SecurityException) {
        null
    }
}
