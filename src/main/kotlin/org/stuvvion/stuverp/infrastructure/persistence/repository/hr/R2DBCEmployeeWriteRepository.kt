package org.stuvvion.stuverp.infrastructure.persistence.repository.hr

import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.hr.EmployeeEntity
import java.util.UUID

interface R2DBCEmployeeWriteRepository : CoroutineCrudRepository<EmployeeEntity, UUID>