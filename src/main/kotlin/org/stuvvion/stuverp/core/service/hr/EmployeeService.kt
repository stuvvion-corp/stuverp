package org.stuvvion.stuverp.core.service.hr

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.Employee
import org.stuvvion.stuverp.core.port.input.hr.ManageEmployeeUseCase
import org.stuvvion.stuverp.core.port.output.hr.EmployeeRepositoryPort
import java.util.*

@Service
class EmployeeService(
    private val employeeRepo: EmployeeRepositoryPort
) : ManageEmployeeUseCase {

    override suspend fun createEmployee(employee: Employee): Employee {
        return employeeRepo.save(employee)
    }

    override suspend fun getEmployee(id: UUID, tenantId: UUID): Employee? {
        return employeeRepo.findById(id, tenantId)
    }

    override suspend fun listEmployees(tenantId: UUID): List<Employee> {
        return employeeRepo.findAll(tenantId)
    }
}
