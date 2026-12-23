package org.stuvvion.stuverp.core.port.output.approval

import java.math.BigDecimal
import java.util.UUID

/** Puerta que otros módulos consultan antes de ejecutar un paso que puede exigir aprobación configurable. */
interface ApprovalGate {
    /** Lanza GlConflictException si hay reglas aplicables al monto y el documento no tiene una solicitud APPROVED. Sin reglas aplicables, no bloquea. */
    suspend fun requireApproved(tenantId: UUID, documentType: String, documentId: UUID, amount: BigDecimal)

    object None : ApprovalGate { override suspend fun requireApproved(tenantId: UUID, documentType: String, documentId: UUID, amount: BigDecimal) = Unit }
}
