package org.stuvvion.stuverp.core.port.output.intake

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class EinvoicingLink(
    val tenantId: UUID, val encryptedKey: String, val connectedOn: LocalDate, val syncedThrough: LocalDate?,
    val lastAttempt: Instant?, val lastError: String?, val connectedBy: UUID,
)

interface EinvoicingLinkRepositoryPort {
    suspend fun find(tenantId: UUID): EinvoicingLink?
    suspend fun save(link: EinvoicingLink)
    suspend fun delete(tenantId: UUID)
}

data class IssuedDocument(val id: UUID, val accessKey: String)

/** La clave no sirve (revocada o sin permiso) o Facturación no responde. El mensaje no lleva datos fiscales. */
class EinvoicingUnavailableException(message: String) : RuntimeException(message)

interface EinvoicingClientPort {
    /** Facturas autorizadas de producción desde [from], de la más reciente a la más antigua. */
    suspend fun authorizedInvoices(apiKey: String, from: LocalDate, offset: Int, limit: Int): List<IssuedDocument>
    /** La respuesta `<autorizacion>` del SRI. */
    suspend fun authorizedXml(apiKey: String, documentId: UUID): String
}
