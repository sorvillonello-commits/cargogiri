package it.cargogiri.ui

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import it.cargogiri.GiroViewModel
import it.cargogiri.data.Stop
import it.cargogiri.parser.ParsedLabel
import it.cargogiri.scan.LabelAnalyzer
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

@Composable
fun ScanScreen(vm: GiroViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var pending by remember { mutableStateOf<ParsedLabel?>(null) }      // etichetta da confermare
    var editing by remember { mutableStateOf<ParsedLabel?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var torch by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var count by remember { mutableStateOf(vm.stops.value.size) }

    val pendingNow by rememberUpdatedState(pending)
    val editingNow by rememberUpdatedState(editing)
    val beeper = remember { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }

    fun added(result: GiroViewModel.AddResult) {
        when (result) {
            is GiroViewModel.AddResult.Added -> { toast = "✓ Aggiunto come n. ${result.number}"; feedback(context, beeper, ok = true) }
            is GiroViewModel.AddResult.Duplicate -> { toast = "Già nel giro (n. ${result.number})"; feedback(context, beeper, ok = false) }
        }
        count = vm.stops.value.size
    }

    val analyzer = remember {
        LabelAnalyzer(
            isPaused = { pendingNow != null || editingNow != null },
            knownCodes = { vm.knownTracking() },
            capPrefixes = { vm.settings.capPrefixes },
            homeCity = { vm.settings.city },
            onLabel = { parsed ->
                ContextCompat.getMainExecutor(context).execute {
                    if (vm.settings.autoAdd && !parsed.needsReview) added(vm.addParsed(parsed))
                    else { pending = parsed; feedback(context, beeper, ok = false) }
                }
            },
            onAlreadyLoaded = { _ ->
                ContextCompat.getMainExecutor(context).execute { toast = "Pacco già caricato" }
            }
        )
    }

    LaunchedEffect(toast) {
        if (toast != null) { delay(1800); toast = null }
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraProvider?.unbindAll() // spegne la fotocamera quando si esce
            analyzer.close()
            beeper.release()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val executor = Executors.newSingleThreadExecutor()
                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener({
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                    // risoluzione alta: serve per leggere bene le scritte piccole
                    val selector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(selector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    analysis.setAnalyzer(executor, analyzer)
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            }
        )

        // barra in alto
        Row(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(onClick = onClose) { Text("Fine") }
            Spacer(Modifier.width(12.dp))
            Text(
                "$count pacchi nel giro", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp,
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(onClick = {
                torch = !torch
                camera?.cameraControl?.enableTorch(torch)
            }) { Text(if (torch) "Luce ON" else "Luce") }
        }

        // mirino
        Box(
            Modifier.align(Alignment.Center).fillMaxWidth(0.85f).height(260.dp)
                .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
        )

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            toast?.let {
                Text(
                    it, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(Color(0xCC1B5E20), RoundedCornerShape(12.dp)).padding(12.dp)
                )
            }

            val p = pending
            if (p != null) {
                ConfirmCard(
                    p,
                    onAdd = { added(vm.addParsed(p)); pending = null },
                    onEdit = { editing = p; pending = null },
                    onSkip = { pending = null }
                )
            } else {
                Text(
                    "Inquadra l'etichetta: codice a barre e indirizzo insieme.",
                    color = Color.White, modifier = Modifier.padding(4.dp)
                )
                OutlinedButton(
                    onClick = { analyzer.forceRead.set(true) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Codice illeggibile? Leggi solo l'indirizzo", color = Color.White) }
            }
        }
    }

    editing?.let { label ->
        EditStopDialog(
            initial = Stop.from(label, 0),
            title = "Correggi indirizzo",
            onDismiss = { editing = null },
            onSave = { s ->
                added(
                    vm.addParsed(
                        label.copy(
                            street = s.street, houseNumber = s.houseNumber, cap = s.cap, city = s.city,
                            extra = s.extra, recipient = s.recipient, needsReview = false
                        )
                    )
                )
                editing = null
            }
        )
    }
}

@Composable
private fun ConfirmCard(p: ParsedLabel, onAdd: () -> Unit, onEdit: () -> Unit, onSkip: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CarrierChip(p.carrier)
                Spacer(Modifier.width(8.dp))
                if (p.needsReview) Text("Controlla l'indirizzo", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            Text(p.shortAddress, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(listOfNotNull(p.cap, p.city).joinToString(" ").ifBlank { "CAP non letto" })
            p.extra?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            p.sortCode?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAdd, enabled = p.street != null || p.cap != null) { Text("Aggiungi") }
                OutlinedButton(onClick = onEdit) { Text("Correggi") }
                TextButton(onClick = onSkip) { Text("Salta") }
            }
        }
    }
}

private fun feedback(context: Context, beeper: ToneGenerator, ok: Boolean) {
    runCatching { beeper.startTone(if (ok) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 150) }
    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
    if (Build.VERSION.SDK_INT >= 26) {
        vibrator.vibrate(VibrationEffect.createOneShot(if (ok) 60 else 200, VibrationEffect.DEFAULT_AMPLITUDE))
    } else {
        @Suppress("DEPRECATION")
        vibrator.vibrate(if (ok) 60L else 200L)
    }
}
