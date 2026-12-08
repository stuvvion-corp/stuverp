package org.stuvvion.stuverp.core.port.output.finance

import org.stuvvion.stuverp.core.model.finance.FixedAsset
import java.util.UUID

interface FixedAssetRepositoryPort {
    suspend fun save(asset: FixedAsset): FixedAsset
    suspend fun findById(id: UUID, tenantId: UUID): FixedAsset?
    suspend fun findAll(tenantId: UUID): List<FixedAsset>
    suspend fun findAllActive(tenantId: UUID): List<FixedAsset>
}