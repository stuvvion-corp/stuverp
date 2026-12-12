package org.stuvvion.stuverp.core.port.output.hr

import org.stuvvion.stuverp.core.model.hr.Employee
import java.util.UUID

interface EmployeeRepositoryPort {
    suspend fun findById(id: UUID, tenantId: UUID): Employee?
    suspend fun findAll(tenantId: UUID): List<Employee>
}