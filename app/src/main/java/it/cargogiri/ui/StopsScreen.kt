package it.cargogiri.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.cargogiri.GiroViewModel
import it.cargogiri.data.GeoStatus
import it.cargogiri.data.Stop
import it.cargogiri.data.StopStatus
import it.cargogiri.parser.Carrier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StopsScreen(
    vm: GiroViewModel,
    onScan: () -> Unit,
    onMap: () -> Unit,
    onSettings: () -> Unit,
    onOptimize: () -> Unit,
    onNavigate: (Stop) -> Unit
) {
    val stops by vm.stops.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val route by vm.route.collectAsStateWithLifecycle()
    val routing by vm.routing.collectAsStateWithLifecycle()
    val routeStale = vm.isRouteStale(route, stops)
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var selected by remember { mutableStateOf<Stop?>(null) }
    var editing by remember { mutableStateOf<Stop?>(null) }
    var addingManual by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openImport(uri)
    }

    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); vm.consumeMessage() }
    }

    val todo = stops.count { it.status == StopStatus.DA_CONSEGNARE }
    val done = stops.count { it.status == StopStatus.CONSEGNATO }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Giro di oggi", fontWeight = FontWeight.Bold)
                        Text("$todo da consegnare · $done consegnati", fontSize = 13.sp)
                    }
                },
                actions = {
                    IconButton(onClick = onMap) { Icon(Icons.Filled.Place, contentDescription = "Mappa") }
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Impostazioni") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Altro") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Importa file iMile / giro") }, onClick = {
                            menu = false
                            pickFile.launch(arrayOf(
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                "text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream"
                            ))
                        })
                        DropdownMenuItem(text = { Text("Aggiungi indirizzo a mano") }, onClick = { menu = false; addingManual = true })
                        DropdownMenuItem(text = { Text("Nuovo giro (svuota)") }, onClick = { menu = false; confirmClear = true })
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onScan,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Scansiona pacchi") }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // riepilogo per corriere + ottimizza
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Carrier.entries.forEach { c ->
                    val n = stops.count { it.carrier == c && it.status == StopStatus.DA_CONSEGNARE }
                    if (n > 0) Row(verticalAlignment = Alignment.CenterVertically) { CarrierChip(c); Text(" $n ") }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onOptimize, enabled = todo > 1) { Text("Ottimizza") }
            }
            // percorso reale in bici (GraphHopper)
            if (routing) {
                Text("🚲 Calcolo il percorso in bici…", modifier = Modifier.padding(horizontal = 16.dp))
            } else route?.let { r ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "🚲 %.1f km · %d min in bici%s".format(
                            r.route.distanceMeters / 1000.0, r.route.timeMillis / 60_000,
                            if (routeStale) " · da aggiornare" else ""
                        ),
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { vm.computeBikeRoute() }) { Text("Ricalcola") }
                }
            }
            val missing = stops.count { it.geo == GeoStatus.NON_TROVATO || it.needsReview }
            if (missing > 0) {
                Text(
                    "⚠ $missing fermate da controllare (tocca per correggere)",
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            HorizontalDivider()

            if (stops.isEmpty()) {
                Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Nessun pacco caricato", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("Tocca \"Scansiona pacchi\" e inquadra le etichette una dopo l'altra.")
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    itemsIndexed(stops, key = { _, s -> s.id }) { i, s ->
                        StopRow(i + 1, s, route?.etaByStopId?.get(s.id)) { selected = s }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    val current = selected?.let { sel -> stops.firstOrNull { it.id == sel.id } }
    current?.let { s ->
        val number = stops.indexOf(s) + 1
        ModalBottomSheet(onDismissRequest = { selected = null }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NumberBadge(number, s.carrier)
                    Spacer(Modifier.width(10.dp))
                    CarrierChip(s.carrier)
                    s.sortCode?.let { Text("  $it", fontWeight = FontWeight.Bold) }
                }
                Text(s.address, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(s.cap, s.city).joinToString(" "))
                s.extra?.let { Text(it) }
                s.recipient?.let { Text("Destinatario: $it", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                s.trackingId?.let { Text("Spedizione: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                geoText(s.geo)?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Button(onClick = { selected = null; onNavigate(s) }, modifier = Modifier.fillMaxWidth()) { Text("Naviga") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.setStatus(s.id, StopStatus.CONSEGNATO); selected = null },
                        modifier = Modifier.weight(1f)
                    ) { Text("Consegnato") }
                    OutlinedButton(
                        onClick = { vm.setStatus(s.id, StopStatus.NON_CONSEGNATO); selected = null },
                        modifier = Modifier.weight(1f)
                    ) { Text("Non consegnato") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { editing = s; selected = null }, modifier = Modifier.weight(1f)) { Text("Correggi") }
                    OutlinedButton(onClick = { vm.move(s.id, -1) }) { Text("▲") }
                    OutlinedButton(onClick = { vm.move(s.id, +1) }) { Text("▼") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.status != StopStatus.DA_CONSEGNARE) {
                        TextButton(onClick = { vm.setStatus(s.id, StopStatus.DA_CONSEGNARE) }) { Text("Rimetti da consegnare") }
                    }
                    if (s.geo == GeoStatus.NON_TROVATO) TextButton(onClick = { vm.retryGeocode(s.id) }) { Text("Riprova posizione") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { vm.remove(s.id); selected = null }) { Text("Elimina", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    editing?.let { s ->
        EditStopDialog(s, "Correggi fermata", onDismiss = { editing = null }, onSave = { vm.update(it); editing = null }, allowCarrier = true)
    }

    if (addingManual) {
        EditStopDialog(
            Stop(carrier = Carrier.ALTRO, trackingId = null, recipient = null, street = null, houseNumber = null,
                cap = null, city = vm.settings.city, extra = null, sortCode = null),
            "Nuova fermata",
            onDismiss = { addingManual = false },
            onSave = {
                vm.addManual(it.street.orEmpty(), it.houseNumber.orEmpty(), it.cap.orEmpty(), it.city.orEmpty(), it.extra.orEmpty(), it.carrier)
                addingManual = false
            },
            allowCarrier = true
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Nuovo giro") },
            text = { Text("Cancello tutte le ${stops.size} fermate di questo giro dal telefono?") },
            confirmButton = { TextButton(onClick = { vm.clearAll(); confirmClear = false }) { Text("Svuota") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annulla") } }
        )
    }
}

@Composable
private fun StopRow(n: Int, s: Stop, eta: Long?, onClick: () -> Unit) {
    val faded = s.status != StopStatus.DA_CONSEGNARE
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NumberBadge(n, s.carrier, faded)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    s.address, fontWeight = FontWeight.Bold, fontSize = 17.sp,
                    color = if (faded) Color.Gray else Color.Unspecified,
                    modifier = Modifier.weight(1f)
                )
                if (eta != null && !faded) {
                    Text("≈ " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(java.util.Date(eta)), fontSize = 14.sp)
                }
            }
            Text(
                listOfNotNull(s.cap, s.carrier.label, s.sortCode, s.extra).joinToString(" · "),
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
            )
            when {
                s.status == StopStatus.CONSEGNATO -> Text("✓ Consegnato", color = Color(0xFF2E7D32), fontSize = 13.sp)
                s.status == StopStatus.NON_CONSEGNATO -> Text("✗ Non consegnato", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                s.needsReview -> Text("⚠ Indirizzo da controllare", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                else -> geoText(s.geo)?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
            }
        }
    }
}

private fun geoText(g: GeoStatus): String? = when (g) {
    GeoStatus.IN_ATTESA -> "Cerco la posizione…"
    GeoStatus.NON_TROVATO -> "⚠ Posizione non trovata"
    GeoStatus.APPROSSIMATO -> "Posizione approssimata (civico non trovato)"
    GeoStatus.TROVATO -> null
}
