package it.cargogiri.parser

/**
 * Lettore delle etichette dei corrieri (InPost, iMile, HRP, ALT + modalità generica).
 *
 * Non dipende da Android: riceve le righe di testo riconosciute (con la loro posizione)
 * e i codici a barre letti, e restituisce l'indirizzo del destinatario.
 */

enum class Carrier(val label: String, val colorHex: Long) {
    INPOST("InPost", 0xFFFFC107),
    IMILE("iMile", 0xFF1565C0),
    HRP("HRP", 0xFF2E7D32),
    ALT("ALT", 0xFF212121),
    ALTRO("Altro", 0xFF757575)
}

data class Pt(val x: Float, val y: Float)

/**
 * Una riga di testo riconosciuta. [points] sono i 4 angoli in senso orario
 * partendo da quello in alto a sinistra (come Text.Line.cornerPoints di ML Kit).
 */
data class OcrLine(val text: String, val points: List<Pt>) {
    companion object {
        fun rect(text: String, left: Int, top: Int, right: Int, bottom: Int) = OcrLine(
            text,
            listOf(
                Pt(left.toFloat(), top.toFloat()), Pt(right.toFloat(), top.toFloat()),
                Pt(right.toFloat(), bottom.toFloat()), Pt(left.toFloat(), bottom.toFloat())
            )
        )
    }
}

/** Riga già raddrizzata, con coordinate allineate agli assi. */
internal data class Box(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerY: Int get() = (top + bottom) / 2
}

data class ScannedCode(val format: String, val value: String)

data class ParsedLabel(
    val carrier: Carrier,
    val trackingId: String?,
    val recipient: String?,
    val street: String?,
    val houseNumber: String?,
    val cap: String?,
    val city: String?,
    val extra: String?,
    val sortCode: String?,
    val needsReview: Boolean
) {
    /** Indirizzo pronto per la ricerca delle coordinate. */
    val geocodeQuery: String
        get() = listOfNotNull(
            listOfNotNull(street, houseNumber).joinToString(" ").ifBlank { null },
            listOfNotNull(cap, city).joinToString(" ").ifBlank { null }
        ).joinToString(", ")

    val shortAddress: String
        get() = listOfNotNull(street, houseNumber).joinToString(" ").ifBlank { "Indirizzo da verificare" }
}

object LabelParser {

    // ---------------------------------------------------------------- codici
    private val INPOST_CODE = Regex("""^\d{9}6(\d{5})\d{9}$""")
    private val IMILE_CODE = Regex("""^6\d{12}$""")
    private val HRP_CODE = Regex("""^16\d{12}$""")
    private val ALT_CODE = Regex("""^(EX\d{16}|ARA\d{5,})$""")

    /** Il codice InPost a 24 cifre contiene il CAP del destinatario (cifre 11-15). */
    fun capFromInpostCode(code: String?): String? =
        code?.let { INPOST_CODE.matchEntire(it)?.groupValues?.get(1) }

    // ---------------------------------------------------------------- testo
    private val STREET_WORDS = listOf(
        "via", "viale", "v\\.le", "vle", "piazza", "p\\.zza", "p\\.za", "piazzale", "p\\.le",
        "corso", "c\\.so", "largo", "vicolo", "v\\.lo", "strada", "str\\.", "borgo", "galleria",
        "lungo[a-z]*", "contrada", "localit[aà]", "loc\\.", "frazione", "fraz\\.", "vico",
        "traversa", "salita", "rampa", "piazzetta", "stradello", "calata", "riva"
    )
    private val STREET_START = Regex(
        "(?<![a-zà-ù])(?i:(" + STREET_WORDS.joinToString("|") + "))(?=[\\s.,]|[A-ZÀ-Ù]|$)"
    )
    private val EXTRA_SPLIT = Regex(
        "(?i)\\s*(?:\\bc/o\\b|\\bc\\.o\\.|\\bpresso\\b|\\bscala\\b|\\bsc\\.|\\binterno\\b|\\bint\\.|\\bpiano\\b|\\bcitofono\\b)"
    )
    private val CAP_TOKEN = Regex("""(?<![\d.,/])(\d{5})(?![\d/])""")
    private val STANDALONE_CAP = Regex("""^\s*(\d{5})\s*$""")
    private val PROVINCE_TAIL = Regex("""(?i)\s*(\(\s*[a-z0-9]{2}\s*\)|\b[a-z][a-z0-9]\b)(\s*\(\s*[a-z0-9]{2}\s*\))?\s*$""")
    private val PHONE = Regex("""(?i)(tel|cell|\+39|telefono|phone)""")

    private val RECIPIENT_ANCHORS = Regex(
        "(?i)(destinatario|deliveryaddress|delivery\\s*address|consignee|recipient|ship\\s*to|^to$|^a:?$|^dest\\.?:?$)"
    )
    private val SENDER_ANCHORS = Regex(
        "(?i)(mittente|senderaddress|sender\\s*address|^sender|^from\\b|^da:|shipper|^mitt\\.?)"
    )

    // Parole che non sono mai il nome del destinatario.
    private val NOT_A_NAME = Regex(
        "(?i)(destinatario|mittente|delivery|sender|consegna|deposito|giro|provincia|data stampa|ship ?date|" +
            "rif\\.|collo|italia|tel\\.|note:|inpost|imile|hr ?parcel|^to$|^\\d+$)"
    )

    /**
     * @param lines righe di testo riconosciute nell'immagine
     * @param codes codici a barre / QR / DataMatrix letti
     * @param homeCapPrefixes prefissi CAP della zona di lavoro (es. "401" per Bologna):
     *        aiutano a distinguere il destinatario dal mittente.
     * @param homeCity città principale della zona, usata per completare l'indirizzo.
     */
    fun parse(
        lines: List<OcrLine>,
        codes: List<ScannedCode>,
        homeCapPrefixes: List<String> = listOf("401"),
        homeCity: String = "Bologna"
    ): ParsedLabel {
        val ordered = deskew(lines)
            .filter { it.text.isNotEmpty() }
            .sortedWith(compareBy({ it.top }, { it.left }))

        val carrier = detectCarrier(ordered, codes)
        val tracking = pickTracking(carrier, codes, ordered)
        val inpostCap = if (carrier == Carrier.INPOST) capFromInpostCode(tracking) else null

        // --------------------------------------------- 1. CAP del destinatario
        val recipientAnchor = ordered.firstOrNull { RECIPIENT_ANCHORS.containsMatchIn(compact(it.text)) || RECIPIENT_ANCHORS.containsMatchIn(it.text) }
        val senderAnchor = ordered.firstOrNull { SENDER_ANCHORS.containsMatchIn(compact(it.text)) || SENDER_ANCHORS.containsMatchIn(it.text) }

        data class CapCandidate(val line: Box, val cap: String, val standalone: Boolean, var score: Int = 0)

        val candidates = ordered.mapNotNull { line ->
            if (PHONE.containsMatchIn(line.text)) return@mapNotNull null
            if (Regex("""\d{9,}""").containsMatchIn(line.text.replace(" ", ""))) return@mapNotNull null
            val fixed = fixDigits(line.text)
            val m = CAP_TOKEN.find(fixed) ?: return@mapNotNull null
            CapCandidate(line, m.groupValues[1], STANDALONE_CAP.matches(fixed))
        }

        val avgH = ordered.map { it.height }.sorted().let { if (it.isEmpty()) 20 else it[it.size / 2] }

        for (c in candidates) {
            if (inpostCap != null && c.cap == inpostCap) c.score += 6
            if (homeCapPrefixes.any { c.cap.startsWith(it) }) c.score += 3
            if (c.standalone) c.score += 1
            if (recipientAnchor != null && c.line.centerY >= recipientAnchor.top - avgH) c.score += 3
            if (senderAnchor != null) {
                val belowSender = c.line.centerY > senderAnchor.top - avgH
                val closeToSender = c.line.centerY - senderAnchor.centerY < avgH * 6
                val recipientBetween = recipientAnchor != null &&
                    recipientAnchor.centerY > senderAnchor.centerY && recipientAnchor.top < c.line.centerY
                if (belowSender && closeToSender && !recipientBetween) c.score -= 4
            }
        }

        val bestCap = candidates.maxByOrNull { it.score }?.cap ?: inpostCap
        // Per cercare la via si preferisce la riga "CAP Città" alla casella grande con il solo CAP.
        val capLine = candidates.filter { it.cap == bestCap }
            .sortedWith(compareBy({ it.standalone }, { -it.score }))
            .firstOrNull()?.line

        // --------------------------------------------- 2. Città
        var city: String? = capLine?.let { cityFromCapLine(fixDigits(it.text), bestCap!!) }
        if (city.isNullOrBlank() && capLine != null) {
            // iMile: ", BOLOGNA" su una riga a parte, vicino al CAP
            val near = ordered.filter { abs(it.centerY - capLine.centerY) < avgH * 3 && it !== capLine }.map { it.text.trim() }
            city = (near.firstOrNull { it.startsWith(",") }
                ?: near.firstOrNull { it.equals(homeCity, ignoreCase = true) })
                ?.trimStart(',', ' ')
                ?.takeIf { Regex("""^[A-Za-zÀ-ÿ' ]{3,}$""").matches(it) }
                ?.let { titleCase(it) }
        }
        if (city != null && city!!.lowercase().replace(" ", "").startsWith(homeCity.lowercase().replace(" ", ""))) city = homeCity

        // --------------------------------------------- 3. Via, civico, nome, note
        var street: String? = null
        var number: String? = null
        var recipient: String? = null
        val extras = mutableListOf<String>()

        if (capLine != null) {
            val above = ordered.filter {
                it !== capLine &&
                    it.bottom <= capLine.bottom &&
                    it.top >= capLine.top - avgH * 9 &&
                    overlapsColumn(it, capLine, avgH) &&
                    !STANDALONE_CAP.matches(it.text)
            }.sortedByDescending { it.top } // dalla più vicina al CAP verso l'alto

            val streetLine = above.firstOrNull { STREET_START.containsMatchIn(it.text) }
                ?: above.take(3).firstOrNull {
                    Regex("""[A-Za-zÀ-ÿ]{3,}\s+.*\d""").containsMatchIn(it.text) &&
                        !NOT_A_NAME.containsMatchIn(it.text) && !looksLikeCode(it.text)
                }

            if (streetLine != null) {
                val parsed = splitStreet(streetLine.text)
                street = parsed.first
                number = parsed.second
                parsed.third?.let { extras += it }

                // righe tra la via e il CAP: civico andato a capo ("- 19/B") oppure note
                above.filter { it !== streetLine && it.centerY > streetLine.bottom - avgH / 3 && it.top < capLine.top }
                    .sortedBy { it.top }
                    .forEach { l ->
                        val t = l.text.trim().trim('.', ',', ' ')
                        val civic = Regex("""^[-–\s]*(\d{1,4}(?:\s*/\s*[A-Za-z0-9]{1,3}|[A-Za-z])?)\s*$""").matchEntire(t)
                        when {
                            civic != null && number == null -> number = civic.groupValues[1].replace(" ", "").uppercase()
                            t.isEmpty() || NOT_A_NAME.containsMatchIn(t) || looksLikeCode(t) -> {}
                            t.trimStart(',', ' ').equals(city, ignoreCase = true) -> {}
                            t.trimStart(',', ' ').equals(homeCity, ignoreCase = true) -> {}
                            else -> extras += t
                        }
                    }

                // nome = riga subito sopra la via (se non è un'intestazione)
                recipient = above.filter { it.top < streetLine.top }
                    .firstOrNull()
                    ?.text?.trim()
                    ?.takeIf { !NOT_A_NAME.containsMatchIn(it) && !STREET_START.containsMatchIn(it) && !CAP_TOKEN.containsMatchIn(fixDigits(it)) }
            }
        }

        if (city.isNullOrBlank() && bestCap != null && bestCap.startsWith("401")) city = "Bologna"

        val sortCode = sortCodeFor(carrier, ordered)

        val needsReview = bestCap == null || street == null || number == null ||
            (inpostCap != null && bestCap != inpostCap)

        return ParsedLabel(
            carrier = carrier,
            trackingId = tracking,
            recipient = recipient,
            street = street,
            houseNumber = number,
            cap = bestCap,
            city = city,
            extra = extras.joinToString(" · ").ifBlank { null },
            sortCode = sortCode,
            needsReview = needsReview
        )
    }

    // =================================================================== aiuti

    internal fun detectCarrier(lines: List<Box>, codes: List<ScannedCode>): Carrier {
        val all = lines.joinToString(" ") { it.text }.lowercase()
        val flat = all.replace(" ", "").replace('0', 'o')
        val values = codes.map { it.value.trim() }
        return when {
            "deliveryaddress" in flat || values.any { ALT_CODE.matches(it) } -> Carrier.ALT
            "inpost" in flat || "inp0st" in all || values.any { INPOST_CODE.matches(it) } -> Carrier.INPOST
            "imile" in flat || ("shipdat" in flat && "sender" in flat) || values.any { IMILE_CODE.matches(it) } -> Carrier.IMILE
            "hrparcel" in flat || "hrparce" in flat || Regex("""\bhrp\b""").containsMatchIn(all) ||
                values.any { HRP_CODE.matches(it) } -> Carrier.HRP
            else -> Carrier.ALTRO
        }
    }

    private fun pickTracking(carrier: Carrier, codes: List<ScannedCode>, lines: List<Box>): String? {
        val values = codes.map { it.value.trim() }.distinct()
        val rule = when (carrier) {
            Carrier.INPOST -> INPOST_CODE
            Carrier.IMILE -> IMILE_CODE
            Carrier.HRP -> HRP_CODE
            Carrier.ALT -> ALT_CODE
            Carrier.ALTRO -> null
        }
        if (rule != null) {
            values.firstOrNull { rule.matches(it) }?.let { return it }
            // codice non letto: proviamo dal testo stampato
            lines.map { it.text.replace(" ", "") }
                .firstNotNullOfOrNull { t -> Regex("[A-Z0-9]{8,}").findAll(t).map { it.value }.firstOrNull { rule.matches(it) } }
                ?.let { return it }
        }
        return values.maxByOrNull { it.length }
    }

    /** Divide "Via delle Moline 15A Luggage" in via, civico, note. */
    fun splitStreet(raw: String): Triple<String?, String?, String?> {
        var text = raw.replace(Regex("""\s+"""), " ").trim().trimEnd('.', ',', ' ', '-')
        var extra: String? = null

        EXTRA_SPLIT.find(text)?.let { m ->
            if (m.range.first > 3) {
                extra = text.substring(m.range.first).trim()
                text = text.substring(0, m.range.first).trim().trimEnd(',', '-', ' ')
            }
        }

        // civico prima della via: "512/8F Via Francesco Zanardi"
        Regex("""^(\d{1,4}[A-Za-z]?(?:\s*/\s*[A-Za-z0-9]{1,3})?)\s*(.+)$""").matchEntire(text)?.let { m ->
            if (STREET_START.find(m.groupValues[2])?.range?.first == 0) {
                return Triple(cleanStreetName(m.groupValues[2]), m.groupValues[1].replace(" ", "").uppercase(), extra)
            }
        }

        val start = STREET_START.find(text)?.range?.first ?: 0
        val body = text.substring(start)

        // civico: ultima sequenza di cifre dopo il nome della via (accetta "n.5", "- 57/1", "Sacco3", "15A")
        val num = Regex("""(?:\b[nN]\.?\s*|[\s,.\-]+|(?<=[a-zA-Zà-ù]))(\d{1,4}(?:\s*/\s*[A-Za-z0-9]{1,3}|[A-Za-z](?![a-z]{2}))?)(?=\b|\s|$|,|[A-Z][a-z])""")
            .findAll(body).lastOrNull() // l'ultimo numero: "P.zza dei Martiri 1943-1945, 5" -> 5

        return if (num != null) {
            val name = body.substring(0, num.range.first)
            val tail = body.substring(num.range.last + 1).trim().trim(',', '.', '-', ' ')
            val ex = listOfNotNull(tail.ifBlank { null }, extra).joinToString(" ").ifBlank { null }
            // "9 c/o" letto male come "9/o"
            val civic = num.groupValues[1].replace(" ", "").uppercase().replace(Regex("""/O$"""), "")
            Triple(cleanStreetName(name), civic, ex)
        } else {
            Triple(cleanStreetName(body), null, extra)
        }
    }

    private fun cleanStreetName(s: String): String? {
        var t = s.trim().trim(',', '-', '.', ' ')
        t = t.replace(Regex("""(?i)\s*\bn\.?$"""), "").trim()
        // "VIACARNACCINI" -> "VIA CARNACCINI"
        t = t.replace(Regex("""^(?i)(via|viale|piazza|corso|largo|vicolo|strada|borgo)(?=[A-Z]{3,})""")) { it.value + " " }
        if (t.isBlank()) return null
        return titleCase(t)
    }

    private fun cityFromCapLine(text: String, cap: String): String? {
        val idx = text.indexOf(cap)
        if (idx < 0) return null
        var rest = text.substring(idx + cap.length).trim().trimStart(',', '-', ' ')
        rest = rest.replace(PROVINCE_TAIL, "").trim()
        rest = rest.replace(PROVINCE_TAIL, "").trim()
        rest = rest.replace('0', 'O') // "B0L0GNA" -> "BOLOGNA"
        rest = rest.replace(Regex("""[^A-Za-zÀ-ÿ' ]"""), "").trim()
        return rest.ifBlank { null }?.let { titleCase(it) }
    }

    private fun sortCodeFor(carrier: Carrier, lines: List<Box>): String? {
        val texts = lines.map { it.text.trim() }
        return when (carrier) {
            Carrier.INPOST -> texts.map { it.replace(" ", "") }
                .firstOrNull { Regex("""^\d[A-Z][A-Z0O]{3}$""").matches(it) }
                ?.let { it.first() + it.drop(1).replace('0', 'O') }
                ?.let { "Giro $it" }
            Carrier.IMILE -> {
                val route = texts.firstNotNullOfOrNull { Regex("""^[←→<>-]*\s*([A-Z]\d{1,2}(?:-[A-Z])?)$""").matchEntire(it)?.groupValues?.get(1) }
                val last4 = texts.firstOrNull { Regex("""^\d{4}$""").matches(it) }
                listOfNotNull(route, last4).joinToString(" · ").ifBlank { null }
            }
            Carrier.ALT -> texts.map { it.replace(" ", "") }
                .firstOrNull { Regex("""^(BO\d{1,2}|B0\d{1,2}|MIXX|[A-Z]{2}\d{2})$""").matches(it) }
                ?.replace("B0", "BO")
            else -> null
        }
    }

    private fun overlapsColumn(a: Box, ref: Box, avgH: Int): Boolean {
        val tol = avgH * 6
        return a.left <= ref.right + tol && a.right >= ref.left - tol && kotlin.math.abs(a.left - ref.left) < avgH * 12
    }

    /** Raddrizza le righe usando l'angolo medio del testo (etichette fotografate storte). */
    internal fun deskew(lines: List<OcrLine>): List<Box> {
        val angles = lines.filter { it.text.trim().length >= 4 && it.points.size == 4 }.map {
            val a = it.points[0]; val b = it.points[1]
            Math.atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble())
        }.sorted()
        val theta = if (angles.isEmpty()) 0.0 else angles[angles.size / 2]
        val c = Math.cos(-theta); val s = Math.sin(-theta)
        return lines.map { l ->
            val xs = l.points.map { (it.x * c - it.y * s) }
            val ys = l.points.map { (it.x * s + it.y * c) }
            Box(l.text.trim(), xs.min().toInt(), ys.min().toInt(), xs.max().toInt(), ys.max().toInt())
        }
    }

    /** Righe che sono codici interni (es. "TK CBT-7", "C2104367301", "18/11/2026"). */
    private fun looksLikeCode(s: String): Boolean {
        val t = s.trim()
        if (Regex("""^\d{1,2}[/.]\d{1,2}[/.]\d{2,4}$""").matches(t)) return true
        if (Regex("""^[\d.,]+$""").matches(t)) return true
        return Regex("""^[A-Z0-9][A-Z0-9 \-/.]*$""").matches(t) && t.any { it.isDigit() } && t.count { it.isLetter() } <= 6
    }

    private fun compact(s: String) = s.replace(" ", "")

    /** Corregge le lettere scambiate per cifre dentro i numeri (es. "4O127" -> "40127"). */
    private fun fixDigits(s: String): String =
        s.replace(Regex("""(?<=\d)[Oo](?=\d)|(?<=\d)[Oo](?=\d{1,3}\b)""")) { "0" }

    private fun titleCase(s: String): String =
        s.lowercase().split(" ").filter { it.isNotBlank() }.joinToString(" ") { w ->
            if (w.length <= 3 && w in setOf("di", "da", "del", "dei", "della", "delle", "dello", "degli", "e", "de", "la", "le", "lo", "il", "in", "al", "san", "s.")) {
                if (w == "san") "San" else w
            } else w.replaceFirstChar { it.uppercase() }
        }.replaceFirstChar { it.uppercase() }

    private fun abs(x: Int) = kotlin.math.abs(x)
}
