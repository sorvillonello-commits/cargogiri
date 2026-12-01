package it.cargogiri.scan

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import it.cargogiri.parser.LabelParser
import it.cargogiri.parser.OcrLine
import it.cargogiri.parser.ParsedLabel
import it.cargogiri.parser.Pt
import it.cargogiri.parser.ScannedCode
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Analizza i fotogrammi della fotocamera:
 *  1. cerca un codice a barre / QR / DataMatrix (veloce);
 *  2. quando trova un pacco nuovo, legge il testo dell'etichetta e lo passa al [LabelParser].
 *
 * Tutto avviene sul telefono, senza internet.
 */
class LabelAnalyzer(
    private val isPaused: () -> Boolean,
    private val knownCodes: () -> Set<String>,
    private val capPrefixes: () -> List<String>,
    private val homeCity: () -> String,
    private val onLabel: (ParsedLabel) -> Unit,
    private val onAlreadyLoaded: (String) -> Unit
) : ImageAnalysis.Analyzer {

    private val scanner: BarcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_CODE_128, Barcode.FORMAT_CODE_39, Barcode.FORMAT_CODE_93,
                Barcode.FORMAT_QR_CODE, Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_ITF, Barcode.FORMAT_PDF417
            )
            .build()
    )
    private val recognizer: TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** Se vero, il prossimo fotogramma viene letto anche senza codice a barre. */
    val forceRead = AtomicBoolean(false)

    private var lastCode: String? = null
    private var lastCodeTime = 0L

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || isPaused()) {
            proxy.close(); return
        }
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)

        scanner.process(image)
            .addOnSuccessListener { barcodes ->
                val codes = barcodes.mapNotNull { b ->
                    b.rawValue?.trim()?.takeIf { it.length >= 6 }?.let { ScannedCode(formatName(b.format), it) }
                }
                val forced = forceRead.getAndSet(false)
                if (codes.isEmpty() && !forced) { proxy.close(); return@addOnSuccessListener }

                // stesso pacco ancora inquadrato: non rileggere
                val key = codes.maxByOrNull { it.value.length }?.value
                val now = System.currentTimeMillis()
                if (!forced && key != null) {
                    if (key in knownCodes()) {
                        if (key != lastCode || now - lastCodeTime > 3000) onAlreadyLoaded(key)
                        lastCode = key; lastCodeTime = now
                        proxy.close(); return@addOnSuccessListener
                    }
                    if (key == lastCode && now - lastCodeTime < 3000) { proxy.close(); return@addOnSuccessListener }
                }

                recognizer.process(image)
                    .addOnSuccessListener { text ->
                        val lines = text.textBlocks.flatMap { it.lines }.map { line ->
                            val corners = line.cornerPoints
                            if (corners != null && corners.size == 4) {
                                OcrLine(line.text, corners.map { Pt(it.x.toFloat(), it.y.toFloat()) })
                            } else {
                                val r = line.boundingBox
                                OcrLine.rect(line.text, r?.left ?: 0, r?.top ?: 0, r?.right ?: 0, r?.bottom ?: 0)
                            }
                        }
                        val parsed = LabelParser.parse(lines, codes, capPrefixes(), homeCity())
                        // serve almeno un codice o un CAP per considerarla un'etichetta
                        if (parsed.trackingId != null || parsed.cap != null) {
                            lastCode = parsed.trackingId ?: key
                            lastCodeTime = System.currentTimeMillis()
                            onLabel(parsed)
                        }
                    }
                    .addOnCompleteListener { proxy.close() }
            }
            .addOnFailureListener { proxy.close() }
    }

    fun close() {
        scanner.close()
        recognizer.close()
    }

    private fun formatName(f: Int) = when (f) {
        Barcode.FORMAT_CODE_128 -> "CODE_128"
        Barcode.FORMAT_CODE_39 -> "CODE_39"
        Barcode.FORMAT_QR_CODE -> "QR_CODE"
        Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
        Barcode.FORMAT_EAN_13 -> "EAN_13"
        Barcode.FORMAT_ITF -> "ITF"
        else -> "ALTRO"
    }
}
