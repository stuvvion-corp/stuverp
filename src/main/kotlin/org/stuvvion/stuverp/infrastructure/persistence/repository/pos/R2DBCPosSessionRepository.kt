package org.stuvvion.stuverp.infrastructure.persistence.repository.pos

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.pos.PosSessionEntity
import java.util.UUID

interface R2DBCPosSessionRepository : CoroutineCrudRepository<PosSessionEntity, UUID>