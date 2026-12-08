package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.pos.PosMapper
import org.stuvvion.stuverp.core.model.pos.PosSession
import org.stuvvion.stuverp.core.port.output.pos.PosSessionRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.pos.R2DBCPosSessionRepository
import java.util.UUID

@Component
class PosSessionPersistenceAdapter(
    private val repo: R2DBCPosSessionRepository
) : PosSessionRepositoryPort {

    override suspend fun save(session: PosSession): PosSession =
        PosMapper.toDomain(repo.save(PosMapper.toEntity(session)))

    override suspend fun findById(id: UUID): PosSession? =
        repo.findById(id)?.let { PosMapper.toDomain(it) }
}