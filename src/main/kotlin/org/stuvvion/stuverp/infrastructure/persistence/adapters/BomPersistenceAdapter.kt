package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.stuvvion.stuverp.application.mapper.operations.BomMapper
import org.stuvvion.stuverp.application.mapper.operations.BomMapper.toComponentEntities
import org.stuvvion.stuverp.application.mapper.operations.BomMapper.toEntity
import org.stuvvion.stuverp.core.model.production.Bom
import org.stuvvion.stuverp.core.port.output.operations.BomRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCBomComponentReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCBomComponentWriteRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCBomReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.operations.R2DBCBomWriteRepository
import java.util.UUID

@Component
class BomPersistenceAdapter(
    private val bomReadRepo: R2DBCBomReadRepository,
    private val bomWriteRepo: R2DBCBomWriteRepository,
    private val componentReadRepo: R2DBCBomComponentReadRepository,
    private val componentWriteRepo: R2DBCBomComponentWriteRepository
) : BomRepositoryPort {

    @Transactional
    override suspend fun save(bom: Bom): Bom {
        val savedEntity = bomWriteRepo.save(bom.toEntity())

        componentWriteRepo.deleteAllByBomId(savedEntity.id)
        val savedComponents = bom.toComponentEntities()
            .map { it.copy(bomId = savedEntity.id) }
            .map { componentWriteRepo.save(it) }

        return BomMapper.toDomain(savedEntity, savedComponents)
    }

    override suspend fun findById(id: UUID, tenantId: UUID): Bom? {
        val entity = bomReadRepo.findByIdAndTenantId(id, tenantId) ?: return null
        val components = componentReadRepo.findAllByBomId(entity.id).toList()
        return BomMapper.toDomain(entity, components)
    }

    override suspend fun findAll(tenantId: UUID): List<Bom> =
        bomReadRepo.findAllByTenantId(tenantId)
            .map { entity ->
                val components = componentReadRepo.findAllByBomId(entity.id).toList()
                BomMapper.toDomain(entity, components)
            }
            .toList()
}