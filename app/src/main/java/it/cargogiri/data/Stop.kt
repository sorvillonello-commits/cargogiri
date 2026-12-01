package it.cargogiri.data

import it.cargogiri.parser.Carrier
import it.cargogiri.parser.ParsedLabel
import java.util.UUID

enum class StopStatus(val label: String) {
    DA_CONSEGNARE("Da consegnare"),
    CONSEGNATO("Consegnato"),
    NON_CONSEGNATO("Non consegnato")
}

enum class GeoStatus { IN_ATTESA, TROVATO, APPROSSIMATO, NON_TROVATO }

data class Stop(
    val id: String = UUID.randomUUID().toString(),
    val carrier: Carrier,
    val trackingId: String?,
    val recipient: String?,
    val street: String?,
    val houseNumber: String?,
    val cap: String?,
    val city: String?,
    val extra: String?,
    val sortCode: String?,
    val lat: Double? = null,
    val lon: Double? = null,
    val geo: GeoStatus = GeoStatus.IN_ATTESA,
    val status: StopStatus = StopStatus.DA_CONSEGNARE,
    val needsReview: Boolean = false,
    val order: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
) {
    val address: String
        get() = listOfNotNull(street, houseNumber).joinToString(" ").ifBlank { "Indirizzo da verificare" }

    val geocodeQuery: String
        get() = listOfNotNull(
            listOfNotNull(street, houseNumber).joinToString(" ").ifBlank { null },
            listOfNotNull(cap, city).joinToString(" ").ifBlank { null }
        ).joinToString(", ")

    val hasPosition: Boolean get() = lat != null && lon != null

    companion object {
        fun from(p: ParsedLabel, order: Int) = Stop(
            carrier = p.carrier,
            trackingId = p.trackingId,
            recipient = p.recipient,
            street = p.street,
            houseNumber = p.houseNumber,
            cap = p.cap,
            city = p.city,
            extra = p.extra,
            sortCode = p.sortCode,
            needsReview = p.needsReview,
            order = order
        )
    }
}
