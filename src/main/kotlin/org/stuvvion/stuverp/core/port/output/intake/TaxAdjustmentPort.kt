package org.stuvvion.stuverp.core.port.output.intake

import org.stuvvion.stuverp.core.model.intake.TaxAdjustment
import java.time.LocalDate
import java.util.UUID

interface TaxAdjustmentRepositoryPort {
    /** false si ese comprobante ya se aplicó a esa factura. */
    suspend fun insert(a: TaxAdjustment): Boolean
    suspend fun byAccessKey(tenantId: UUID, accessKey: String): List<TaxAdjustment>
    suspend fun between(tenantId: UUID, from: LocalDate, to: LocalDate): List<TaxAdjustment>
}
