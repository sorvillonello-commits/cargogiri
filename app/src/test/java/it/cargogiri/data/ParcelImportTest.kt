package it.cargogiri.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ParcelImportTest {

    /** Costruisce un piccolo .xlsx con la stessa struttura dell'export di ds.imile.com (dati inventati). */
    private fun xlsx(rows: List<List<String>>): ByteArray {
        val strings = rows.flatten().distinct()
        val shared = strings.joinToString("", "<?xml version=\"1.0\"?><sst>", "</sst>") { "<si><t>${it}</t></si>" }
        val cols = "ABCDEFGHIJKLMNOPQRSTUVWX"
        val sheet = rows.mapIndexed { r, row ->
            row.mapIndexed { c, v -> "<c r=\"${cols[c]}${r + 1}\" t=\"s\"><v>${strings.indexOf(v)}</v></c>" }
                .joinToString("", "<row r=\"${r + 1}\">", "</row>")
        }.joinToString("", "<?xml version=\"1.0\"?><worksheet><sheetData>", "</sheetData></worksheet>")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("xl/sharedStrings.xml")); z.write(shared.toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml")); z.write(sheet.toByteArray()); z.closeEntry()
        }
        return out.toByteArray()
    }

    private val header = listOf("waybillNo", "clientName", "dispatchStation", "stockRelegation", "dispatchAging", "province",
        "city", "zipCode", "address", "tel", "receiveDate", "inboundDate", "lastScanTime", "lastScanType", "lastScanSite", "lastUpdName")

    private fun row(w: String, addr: String, cap: String, type: String, who: String) =
        listOf(w, "Shein - ITA", "BOL 01", "Station", "1.0", "BOLOGNA", "BOLOGNA", cap, addr, "+390000000000",
            "2026-12-01 10:00:00", "2026-12-01 11:00:00", "2026-12-02 08:00:00", type, "BOL 01", who)

    @Test fun exportImileDivisoPerRider() {
        val bytes = xlsx(listOf(
            header,
            row("6111000000001", "Via Mario Rossi 12", "40126", "Out For Delivery", "Rider Uno"),
            row("6111000000002", "via giuseppe verdi 3 piano 2", "40129", "Out For Delivery", "Rider Due"),
            row("6111000000003", "Piazza Maggiore 1", "40124", "Arrive", "Magazzino BOL 01")
        ))
        val list = ParcelImport.read(bytes.inputStream())
        assertEquals(3, list.size)
        assertEquals("6111000000001", list[0].waybill)
        assertEquals("12", list[0].houseNumber)
        assertEquals("40126", list[0].cap)
        assertEquals("Bologna", list[0].city)
        assertEquals("Rider Uno", list[0].rider)
        assertEquals("Rider Due", list[1].rider)
        assertEquals("3", list[1].houseNumber)
        // ancora in magazzino: nessun rider
        assertNull(list[2].rider)
    }

    @Test fun giroInviatoComeCsv() {
        val parcels = listOf(ImportedParcel("6111000000001", "Via Mario Rossi", "12", null, "40126", "Bologna", "Rider Uno"))
        val back = ParcelImport.read(ParcelImport.toCsv(parcels).byteInputStream())
        assertEquals(parcels, back)
    }
}
