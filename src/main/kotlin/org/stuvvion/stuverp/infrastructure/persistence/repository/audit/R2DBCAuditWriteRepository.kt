package org.stuvvion.stuverp.infrastructure.persistence.repository.audit

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.audit.AuditLogEntity
import java.util.UUID

interface R2DBCAuditWriteRepository : CoroutineCrudRepository<AuditLogEntity, UUID>