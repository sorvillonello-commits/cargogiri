package it.cargogiri.parser

import it.cargogiri.geo.BikeRoute
import it.cargogiri.geo.LatLon
import it.cargogiri.geo.RouteParts
import it.cargogiri.geo.RouteOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Etichette ricostruite dai layout reali di InPost, HRP, ALT e iMile
 * (nomi e civici inventati). Formato file: "R left top right bottom testo" e "#CODE formato valore".
 */
class LabelParserTest {

    private fun parse(name: String): ParsedLabel {
        val text = javaClass.classLoader!!.getResource("etichette/$name")!!.readText()
        val lines = mutableListOf<OcrLine>()
        val codes = mutableListOf<ScannedCode>()
        text.lines().filter { it.isNotBlank() }.forEach { l ->
            val p = l.split("\t")
            if (p[0] == "#CODE") codes += ScannedCode(p[1], p[2])
            else lines += OcrLine.rect(p.drop(5).joinToString("\t"), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt())
        }
        return LabelParser.parse(lines, codes)
    }

    private fun check(p: ParsedLabel, carrier: Carrier, street: String, number: String, cap: String) {
        assertEquals(carrier, p.carrier)
        assertEquals(street, p.street)
        assertEquals(number, p.houseNumber)
        assertEquals(cap, p.cap)
        assertEquals("Bologna", p.city)
        assertFalse("non dovrebbe chiedere verifica", p.needsReview)
    }

    @Test fun inpost() {
        val p = parse("inpost.txt")
        check(p, Carrier.INPOST, "Via Delle Moline", "15A", "40126")
        assertEquals("Giro 2DBOL", p.sortCode)
        assertTrue(p.extra!!.contains("Luggage"))
    }

    @Test fun hrp() = check(parse("hrp.txt"), Carrier.HRP, "Via San Donato", "82/3", "40127")

    @Test fun alt() {
        // il mittente è "HRP" ma l'etichetta è ALT
        val p = parse("alt.txt")
        check(p, Carrier.ALT, "Via Francesco Zanardi", "512/8F", "40131")
    }

    @Test fun imile() {
        val p = parse("imile.txt")
        check(p, Carrier.IMILE, "Via Emilio Zago", "20", "40128")
        assertEquals("residenza universitaria", p.extra)
        assertEquals("K10 · 2578", p.sortCode)
    }

    @Test fun corriereSconosciuto() {
        val p = parse("generico.txt")
        check(p, Carrier.ALTRO, "Viale Aldo Moro", "30", "40127")
        assertEquals("scala B", p.extra)
    }

    @Test fun viaConNumeriNelNome() {
        val p = parse("generico2.txt")
        check(p, Carrier.ALTRO, "P.zza dei Martiri 1943-1945", "5", "40121")
    }

    @Test fun capNelCodiceInPost() {
        assertEquals("40127", LabelParser.capFromInpostCode("880030072640127048499148"))
        assertEquals("40133", LabelParser.capFromInpostCode("800000085640133562558593"))
    }

    @Test fun civici() {
        assertEquals("57/1", LabelParser.splitStreet("VIA CARNACCINI - 57/1").second)
        assertEquals("5", LabelParser.splitStreet("Via Corrado Masetti n. 5, Presso").second)
        assertEquals("9", LabelParser.splitStreet("Via Argia Magazzari 9 c/o Guardia di").second)
        assertEquals("3", LabelParser.splitStreet("Via Giovanni Antonio Sacco3").second)
    }

    @Test fun ottimizzazione() {
        val pts = listOf(LatLon(44.5075, 11.3510), LatLon(44.4938, 11.3430), LatLon(44.5140, 11.3700), LatLon(44.4990, 11.3300))
        val start = LatLon(44.4949, 11.3426)
        val order = RouteOptimizer.order(start, pts)
        assertEquals(pts.indices.toList(), order.sorted())
        assertTrue(RouteOptimizer.totalMeters(start, order.map { pts[it] }) <= RouteOptimizer.totalMeters(start, pts))
    }

    @Test fun giroSpezzatoInTratti() {
        // 12 punti con massimo 5 per richiesta: 3 richieste, nessun tratto perso
        val pts = (0 until 12).toList()
        val parts = RouteParts.chunks(pts, 5)
        assertEquals(listOf(listOf(0, 1, 2, 3, 4), listOf(4, 5, 6, 7, 8), listOf(8, 9, 10, 11)), parts)
        assertEquals(pts.size - 1, parts.sumOf { it.size - 1 })
        assertEquals(listOf(pts), RouteParts.chunks(pts, 50))

        val a = BikeRoute(listOf(LatLon(0.0, 0.0), LatLon(1.0, 1.0)), 100.0, 60_000, listOf(60_000), listOf(100.0))
        val b = BikeRoute(listOf(LatLon(1.0, 1.0), LatLon(2.0, 2.0)), 50.0, 30_000, listOf(30_000), listOf(50.0))
        val m = RouteParts.merge(listOf(a, b))
        assertEquals(3, m.geometry.size)
        assertEquals(150.0, m.distanceMeters, 0.001)
        assertEquals(listOf(60_000L, 30_000L), m.legTimesMillis)
    }
}
