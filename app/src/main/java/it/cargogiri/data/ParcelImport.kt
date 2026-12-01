package it.cargogiri.data

import it.cargogiri.parser.LabelParser
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Un pacco letto da un file (export di ds.imile.com o giro inviato da un'altra copia di CargoGiri). */
data class ImportedParcel(
    val waybill: String,
    val street: String?,
    val houseNumber: String?,
    val extra: String?,
    val cap: String?,
    val city: String?,
    /** rider che ha scansionato il pacco in consegna (Out For Delivery); null se ancora in magazzino */
    val rider: String?
)

/**
 * Legge i file dei pacchi:
 *  - export Excel di ds.imile.com ("Pending OFD", "Driver inventory"...);
 *  - file .csv di CargoGiri (giro diviso e inviato a un rider).
 */
object ParcelImport {

    const val CSV_HEADER = "cargogiri;waybill;via;civico;note;cap;citta;rider"

    fun read(input: InputStream, fileName: String? = null): List<ImportedParcel> {
        val bytes = input.readBytes()
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        return if (isZip) readXlsx(bytes) else readCsv(String(bytes, Charsets.UTF_8))
    }

    // ---------------- Excel (.xlsx) ----------------

    fun readXlsx(bytes: ByteArray): List<ImportedParcel> {
        var shared: ByteArray? = null
        var sheet: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                when {
                    e.name == "xl/sharedStrings.xml" -> shared = zip.readBytes()
                    e.name == "xl/worksheets/sheet1.xml" -> sheet = zip.readBytes()
                    sheet == null && Regex("""xl/worksheets/sheet\d+\.xml""").matches(e.name) -> sheet = zip.readBytes()
                }
            }
        }
        val strings = shared?.let { sharedStrings(it) } ?: emptyList()
        val rows = sheetRows(sheet ?: throw IllegalArgumentException("Foglio non trovato nel file"), strings)
        return fromTable(rows)
    }

    private fun dom(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        .newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun sharedStrings(bytes: ByteArray): List<String> {
        val si = dom(bytes).getElementsByTagName("si")
        return (0 until si.length).map { i ->
            val ts = (si.item(i) as Element).getElementsByTagName("t")
            (0 until ts.length).joinToString("") { ts.item(it).textContent }
        }
    }

    /** Righe del foglio come mappa colonna -> testo (A, B, C...). */
    private fun sheetRows(bytes: ByteArray, strings: List<String>): List<Map<String, String>> {
        val rows = dom(bytes).getElementsByTagName("row")
        return (0 until rows.length).map { r ->
            val cells = (rows.item(r) as Element).getElementsByTagName("c")
            (0 until cells.length).associate { i ->
                val c = cells.item(i) as Element
                val col = c.getAttribute("r").takeWhile { it.isLetter() }
                val v = c.getElementsByTagName("v").item(0)?.textContent
                val text = when (c.getAttribute("t")) {
                    "s" -> v?.toIntOrNull()?.let { strings.getOrNull(it) }
                    "inlineStr" -> c.getElementsByTagName("t").let { ts -> (0 until ts.length).joinToString("") { ts.item(it).textContent } }
                    else -> v
                }.orEmpty()
                col to text.trim()
            }
        }
    }

    // nomi delle colonne: chiavi interne dell'export iMile e nomi visibili sul sito
    private val COL_WAYBILL = listOf("waybillno", "waybill number", "waybill")
    private val COL_ADDRESS = listOf("address", "delivery address")
    private val COL_CAP = listOf("zipcode", "postal code for delivery", "postal code")
    private val COL_CITY = listOf("city", "delivery city")
    private val COL_SCANNER = listOf("lastupdname", "latest scanners")
    private val COL_SCANTYPE = listOf("lastscantype", "latest scanning types")
    private val COL_DA = listOf("da", "driver", "courier")

    private fun fromTable(rows: List<Map<String, String>>): List<ImportedParcel> {
        val headerIdx = rows.indexOfFirst { r -> r.values.any { it.lowercase() in COL_WAYBILL } }
        if (headerIdx < 0) throw IllegalArgumentException("Non sembra un export iMile: manca la colonna del codice")
        val header = rows[headerIdx].mapValues { it.value.lowercase() }
        fun col(names: List<String>) = header.entries.firstOrNull { it.value in names }?.key

        val cWay = col(COL_WAYBILL)!!
        val cAddr = col(COL_ADDRESS)
        val cCap = col(COL_CAP)
        val cCity = col(COL_CITY)
        val cScanner = col(COL_SCANNER)
        val cType = col(COL_SCANTYPE)
        val cDa = col(COL_DA)

        return rows.drop(headerIdx + 1).mapNotNull { r ->
            val waybill = r[cWay]?.trim().orEmpty()
            if (waybill.isBlank()) return@mapNotNull null
            val da = cDa?.let { r[it] }?.ifBlank { null }
            val outForDelivery = cType?.let { r[it] }?.contains("out for delivery", ignoreCase = true) == true
            val rider = da ?: if (outForDelivery) cScanner?.let { r[it] }?.ifBlank { null } else null
            val (street, number, extra) = LabelParser.splitStreet(cAddr?.let { r[it] }.orEmpty())
            ImportedParcel(
                waybill = waybill,
                street = street, houseNumber = number, extra = extra,
                cap = cCap?.let { r[it] }?.filter { it.isDigit() }?.ifBlank { null },
                city = cCity?.let { r[it] }?.let { titleCity(it) }?.ifBlank { null },
                rider = rider
            )
        }
    }

    private fun titleCity(s: String) = s.lowercase().split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    // ---------------- CSV di CargoGiri ----------------

    fun toCsv(parcels: List<ImportedParcel>): String = buildString {
        appendLine(CSV_HEADER)
        parcels.forEach { p ->
            appendLine(listOf("1", p.waybill, p.street, p.houseNumber, p.extra, p.cap, p.city, p.rider)
                .joinToString(";") { (it ?: "").replace(";", ",").replace("\n", " ") })
        }
    }

    fun readCsv(text: String): List<ImportedParcel> {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty() || !lines[0].trim().startsWith("cargogiri;")) {
            throw IllegalArgumentException("File non riconosciuto: usa l'export di ds.imile.com o un giro di CargoGiri")
        }
        return lines.drop(1).mapNotNull { line ->
            val f = line.split(";").map { it.trim().ifBlank { null } }
            val waybill = f.getOrNull(1) ?: return@mapNotNull null
            ImportedParcel(waybill, f.getOrNull(2), f.getOrNull(3), f.getOrNull(4), f.getOrNull(5), f.getOrNull(6), f.getOrNull(7))
        }
    }
}
