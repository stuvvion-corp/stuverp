package org.stuvvion.stuverp.core.port.output.operations

import org.stuvvion.stuverp.core.model.procurement.VendorQuote
import java.util.UUID

interface VendorQuoteRepositoryPort {
    suspend fun findById(id: UUID, tenantId: UUID): VendorQuote?
}