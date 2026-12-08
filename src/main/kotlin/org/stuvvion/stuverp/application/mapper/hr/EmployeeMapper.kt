package org.stuvvion.stuverp.application.mapper.hr

import org.stuvvion.stuverp.core.model.hr.Employee
import org.stuvvion.stuverp.infrastructure.persistence.entity.hr.EmployeeEntity

object EmployeeMapper {
    fun toDomain(entity: EmployeeEntity): Employee = Employee(
        id = entity.id,
        tenantId = entity.tenantId,
        firstName = entity.firstName,
        lastName = entity.lastName,
        rucOrCedula = entity.rucOrCedula,
        email = entity.email,
        hireDate = entity.hireDate,
        baseSalary = entity.baseSalary,
        departmentId = entity.departmentId
    )

    fun toEntity(domain: Employee): EmployeeEntity = EmployeeEntity(
        id = domain.id,
        tenantId = domain.tenantId,
        firstName = domain.firstName,
        lastName = domain.lastName,
        rucOrCedula = domain.rucOrCedula,
        email = domain.email,
        baseSalary = domain.baseSalary,
        hireDate = domain.hireDate,
        departmentId = domain.departmentId
    )
}