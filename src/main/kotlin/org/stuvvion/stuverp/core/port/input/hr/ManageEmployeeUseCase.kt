package org.stuvvion.stuverp.core.port.input.hr

import org.stuvvion.stuverp.core.model.hr.Employee
import java.util.UUID

interface ManageEmployeeUseCase {
    suspend fun createEmployee(employee: Employee): Employee
    suspend fun getEmployee(id: UUID, tenantId: UUID): Employee?
    suspend fun listEmployees(tenantId: UUID): List<Employee>
}