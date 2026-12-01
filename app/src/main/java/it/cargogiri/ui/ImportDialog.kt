package it.cargogiri.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.core.content.FileProvider
import it.cargogiri.data.ImportedParcel
import it.cargogiri.data.ParcelImport
import java.io.File

/**
 * Dopo aver aperto un export iMile: i pacchi già scansionati in consegna sono divisi per rider.
 * Per ognuno puoi caricarli su questo telefono o inviarli al rider (WhatsApp ecc.).
 * I pacchi ancora in magazzino si possono dividere per CAP.
 */
@Composable
fun ImportDialog(
    parcels: List<ImportedParcel>,
    onLoad: (List<ImportedParcel>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val byRider = remember(parcels) { parcels.filter { it.rider != null }.groupBy { it.rider!! }.toSortedMap() }
    val unassigned = remember(parcels) { parcels.filter { it.rider == null } }
    val caps = remember(unassigned) { unassigned.groupBy { it.cap ?: "—" }.toSortedMap() }
    var selectedCaps by remember(caps) { mutableStateOf(caps.keys.toSet()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${parcels.size} pacchi nel file") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (byRider.size == 1 && unassigned.isEmpty()) {
                    Text("Giro di ${byRider.keys.first()}", fontWeight = FontWeight.Bold)
                } else if (byRider.isNotEmpty()) {
                    Text("Già in consegna, per rider", fontWeight = FontWeight.Bold)
                }
                byRider.forEach { (rider, list) ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("$rider · ${list.size} pacchi", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(capSummary(list), fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onLoad(list) }) { Text("Carica qui") }
                                OutlinedButton(onClick = { shareGiro(context, rider, list) }) { Text("Invia al rider") }
                            }
                        }
                    }
                }

                if (unassigned.isNotEmpty()) {
                    if (byRider.isNotEmpty()) HorizontalDivider()
                    Text("Ancora in magazzino · ${unassigned.size} pacchi", fontWeight = FontWeight.Bold)
                    Text("Nessun rider li ha ancora scansionati in consegna. Puoi dividerli per CAP:", fontSize = 12.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        caps.forEach { (cap, list) ->
                            FilterChip(
                                selected = cap in selectedCaps,
                                onClick = { selectedCaps = if (cap in selectedCaps) selectedCaps - cap else selectedCaps + cap },
                                label = { Text("$cap · ${list.size}") }
                            )
                        }
                    }
                    val chosen = unassigned.filter { (it.cap ?: "—") in selectedCaps }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { onLoad(chosen) }, enabled = chosen.isNotEmpty()) { Text("Carica ${chosen.size}") }
                        OutlinedButton(onClick = { shareGiro(context, "CAP " + selectedCaps.sorted().joinToString("-"), chosen) }, enabled = chosen.isNotEmpty()) {
                            Text("Invia")
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (byRider.size + (if (unassigned.isEmpty()) 0 else 1) > 1) {
                TextButton(onClick = { onLoad(parcels) }) { Text("Carica tutti (${parcels.size})") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } }
    )
}

private fun capSummary(list: List<ImportedParcel>): String =
    "CAP " + list.groupingBy { it.cap ?: "—" }.eachCount().toSortedMap().entries.joinToString("  ") { "${it.key} (${it.value})" }

/** Crea il file del giro e apre la condivisione (WhatsApp, Telegram, email...). */
fun shareGiro(context: Context, name: String, parcels: List<ImportedParcel>) {
    val dir = File(context.cacheDir, "giri").apply { mkdirs() }
    val safe = name.replace(Regex("[^A-Za-z0-9]+"), "_").trim('_').ifBlank { "rider" }
    val file = File(dir, "giro_$safe.csv")
    file.writeText(ParcelImport.toCsv(parcels))
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TEXT, "Giro CargoGiri per $name: ${parcels.size} pacchi. Apri il file con CargoGiri.")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Invia il giro di $name"))
}
