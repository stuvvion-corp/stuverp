package org.stuvvion.stuverp.infrastructure.gateway.fiscal

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.port.output.fiscal.FiscalInvoicingPort
import org.stuvvion.stuverp.core.port.output.fiscal.FiscalServiceNotConfiguredException
import org.stuvvion.stuverp.core.port.output.fiscal.FiscalSubmission
import java.util.UUID

/**
 * Adaptador por defecto (reemplazar por el HTTP real al decidir la autenticación ERP→Facturación): falla de forma EXPLÍCITA y reintentable (el SyncWorker lo deja en cola / dead-letter).
 * Antes el ERP "simulaba" el envío al SRI; ahora no finge nada.
 * PENDIENTE (decisión abierta, ver docs/ERP-SEPARACION.md §4): cómo autentica el ERP ante Facturación en un job de fondo
 * (token de servicio sin org_id vs. reenvío del token del usuario). Hasta decidirlo no hay adaptador HTTP real.
 */
@Component
class UnconfiguredFiscalInvoicingAdapter : FiscalInvoicingPort {
    override suspend fun submitInvoice(organizationId: UUID, erpInvoiceId: UUID, idempotencyKey: String): FiscalSubmission =
        throw FiscalServiceNotConfiguredException("Facturación Electrónica (stuvfact) no está integrada todavía")
}
