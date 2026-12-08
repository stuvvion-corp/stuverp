package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.finance.FixedAsset
import org.stuvvion.stuverp.core.port.output.finance.FixedAssetRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.entity.finance.FixedAssetEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.finance.R2DBCAssetReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.finance.R2DBCAssetWriteRepository
import java.util.UUID

@Component
class FinancePersistenceAdapter(
    private val readRepo: R2DBCAssetReadRepository,
    private val writeRepo: R2DBCAssetWriteRepository
) : FixedAssetRepositoryPort {

    override suspend fun save(asset: FixedAsset): FixedAsset =
        writeRepo.save(asset.toEntity()).toDomain()

    override suspend fun findById(id: UUID, tenantId: UUID): FixedAsset? =
        readRepo.findByIdAndTenantId(id, tenantId)?.toDomain()

    override suspend fun findAll(tenantId: UUID): List<FixedAsset> =
        readRepo.findAllByTenantId(tenantId).map { it.toDomain() }.toList()

    override suspend fun findAllActive(tenantId: UUID): List<FixedAsset> =
        readRepo.findAllByTenantIdAndStatus(tenantId, "ACTIVE").map { it.toDomain() }.toList()

    private fun FixedAsset.toEntity() = FixedAssetEntity(
        id                      = id,
        tenantId                = tenantId,
        name                    = name,
        purchaseDate            = purchaseDate,
        purchasePrice           = purchasePrice,
        residualValue           = residualValue,
        usefulLifeMonths        = usefulLifeMonths,
        accumulatedDepreciation = accumulatedDepreciation,
        lastDepreciationDate    = lastDepreciationDate,
        status                  = if (isActive) "ACTIVE" else "INACTIVE"
    )

    private fun FixedAssetEntity.toDomain() = FixedAsset(
        id                      = id,
        tenantId                = tenantId,
        name                    = name,
        purchaseDate            = purchaseDate,
        purchasePrice           = purchasePrice,
        residualValue           = residualValue,
        usefulLifeMonths        = usefulLifeMonths,
        accumulatedDepreciation = accumulatedDepreciation,
        lastDepreciationDate    = lastDepreciationDate,
        isActive                = status == "ACTIVE"
    )
}