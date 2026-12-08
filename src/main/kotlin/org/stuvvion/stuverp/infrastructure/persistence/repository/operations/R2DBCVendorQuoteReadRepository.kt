package org.stuvvion.stuverp.infrastructure.persistence.repository.operations

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.operations.VendorQuoteEntity
import java.util.UUID

interface R2DBCVendorQuoteReadRepository : CoroutineCrudRepository<VendorQuoteEntity, UUID> {
    suspend fun findByIdAndTenantId(id: UUID, tenantId: UUID): VendorQuoteEntity?
}