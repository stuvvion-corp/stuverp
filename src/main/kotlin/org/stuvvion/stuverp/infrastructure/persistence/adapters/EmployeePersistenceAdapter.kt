package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.hr.HRMapper
import org.stuvvion.stuverp.core.model.hr.Employee
import org.stuvvion.stuverp.core.port.output.hr.EmployeeRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.hr.R2DBCEmployeeReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.hr.R2DBCEmployeeWriteRepository
import java.util.*

@Component
class EmployeePersistenceAdapter(
    private val readRepo: R2DBCEmployeeReadRepository,
    private val writeRepo: R2DBCEmployeeWriteRepository
) : EmployeeRepositoryPort {
    override suspend fun save(employee: Employee) = HRMapper.toDomain(writeRepo.save(HRMapper.toEntity(employee)))

    override suspend fun findById(id: UUID, tenantId: UUID) =
        readRepo.findByIdAndTenantId(id, tenantId)?.let { HRMapper.toDomain(it) }

    override suspend fun findAll(tenantId: UUID) =
        readRepo.findAllByTenantId(tenantId).map { HRMapper.toDomain(it) }.toList()
}