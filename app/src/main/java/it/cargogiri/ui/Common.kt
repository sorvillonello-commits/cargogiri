package it.cargogiri.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.cargogiri.data.Stop
import it.cargogiri.parser.Carrier

fun carrierColor(c: Carrier) = Color(c.colorHex)

fun carrierTextColor(c: Carrier) = if (c == Carrier.INPOST) Color.Black else Color.White

@Composable
fun CarrierChip(c: Carrier) {
    Text(
        c.label,
        color = carrierTextColor(c),
        fontWeight = FontWeight.Bold,
        fontSize = 13.sp,
        modifier = Modifier.background(carrierColor(c), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
fun NumberBadge(n: Int, c: Carrier, faded: Boolean = false) {
    Box(
        Modifier.size(36.dp).background(if (faded) Color.LightGray else carrierColor(c), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text("$n", color = if (faded) Color.DarkGray else carrierTextColor(c), fontWeight = FontWeight.Bold)
    }
}

/** Apre la navigazione verso la fermata nell'app di mappe scelta (OsmAnd, Organic Maps, Google Maps...). */
fun navigateTo(context: Context, stop: Stop) {
    val label = Uri.encode("${stop.address} ${stop.cap ?: ""}")
    val uri = if (stop.hasPosition) Uri.parse("geo:${stop.lat},${stop.lon}?q=${stop.lat},${stop.lon}($label)")
    else Uri.parse("geo:0,0?q=${Uri.encode(stop.geocodeQuery)}")
    try {
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, uri), "Naviga con"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "Installa un'app di navigazione (es. OsmAnd o Organic Maps)", Toast.LENGTH_LONG).show()
    }
}

@Composable
fun EditStopDialog(
    initial: Stop,
    title: String,
    onDismiss: () -> Unit,
    onSave: (Stop) -> Unit,
    allowCarrier: Boolean = false
) {
    var street by remember { mutableStateOf(initial.street.orEmpty()) }
    var number by remember { mutableStateOf(initial.houseNumber.orEmpty()) }
    var cap by remember { mutableStateOf(initial.cap.orEmpty()) }
    var city by remember { mutableStateOf(initial.city.orEmpty()) }
    var extra by remember { mutableStateOf(initial.extra.orEmpty()) }
    var recipient by remember { mutableStateOf(initial.recipient.orEmpty()) }
    var carrier by remember { mutableStateOf(initial.carrier) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(street, { street = it }, label = { Text("Via / Piazza") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(number, { number = it }, label = { Text("Civico") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        cap, { cap = it.filter { ch -> ch.isDigit() }.take(5) }, label = { Text("CAP") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(city, { city = it }, label = { Text("Città") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(extra, { extra = it }, label = { Text("Note (presso, scala, citofono...)") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(recipient, { recipient = it }, label = { Text("Destinatario (facoltativo)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (allowCarrier) {
                    Text("Corriere")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Carrier.entries.forEach { c ->
                            FilterChip(selected = carrier == c, onClick = { carrier = c }, label = { Text(c.label, fontSize = 12.sp) })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = street.isNotBlank() || cap.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            street = street.trim().ifBlank { null }, houseNumber = number.trim().ifBlank { null },
                            cap = cap.trim().ifBlank { null }, city = city.trim().ifBlank { null },
                            extra = extra.trim().ifBlank { null }, recipient = recipient.trim().ifBlank { null },
                            carrier = carrier
                        )
                    )
                }
            ) { Text("Salva") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } }
    )
}
