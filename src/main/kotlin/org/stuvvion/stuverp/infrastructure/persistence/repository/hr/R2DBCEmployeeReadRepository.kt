package org.stuvvion.stuverp.infrastructure.persistence.repository.hr

import kotlinx.coroutines.flow.Flow
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.hr.EmployeeEntity
import java.util.UUID

interface R2DBCEmployeeReadRepository : CoroutineCrudRepository<EmployeeEntity, UUID> {
    suspend fun findByIdAndTenantId(id: UUID, tenantId: UUID): EmployeeEntity?
    fun findAllByTenantId(tenantId: UUID): Flow<EmployeeEntity>
}