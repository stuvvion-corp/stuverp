package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.operations.VendorQuoteMapper.toDomain
import org.stuvvion.stuverp.core.model.procurement.VendorQuote
import org.stuvvion.stuverp.core.port.output.operations.VendorQuoteRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCVendorQuoteReadRepository
import java.util.UUID

@Component
class QuotePersistenceAdapter(
    private val quoteReadRepo: R2DBCVendorQuoteReadRepository
) : VendorQuoteRepositoryPort {

    override suspend fun findById(id: UUID, tenantId: UUID): VendorQuote? =
        quoteReadRepo.findByIdAndTenantId(id, tenantId)?.toDomain()
}
