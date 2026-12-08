package org.stuvvion.stuverp.core.port.output.fiscal

import java.util.UUID

/**
 * Anti-corruption layer hacia STUVVION Facturación Electrónica (`stuvfact`). El ERP NO firma, NO habla con el SRI,
 * NO asigna secuenciales fiscales y NO comparte BD con Facturación: solo pide emisión por API versionada con idempotencia
 * (idempotencyKey = id del documento del ERP).
 */
interface FiscalInvoicingPort {
    suspend fun submitInvoice(organizationId: UUID, erpInvoiceId: UUID, idempotencyKey: String): FiscalSubmission
}

sealed interface FiscalSubmission {
    /** Facturación aceptó la solicitud (HTTP 202); el estado final se consulta/recibe por evento. */
    data class Accepted(val fiscalDocumentId: UUID) : FiscalSubmission
}

class FiscalServiceNotConfiguredException(message: String) : RuntimeException(message)
