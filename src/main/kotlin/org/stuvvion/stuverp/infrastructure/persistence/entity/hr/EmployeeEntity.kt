package org.stuvvion.stuverp.infrastructure.persistence.entity.hr

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("employees")
data class EmployeeEntity(
    @Id val id: UUID,
    @Column("tenant_id")
    val tenantId: UUID,
    val firstName: String,
    val lastName: String,
    val rucOrCedula: String,
    val email: String,
    val baseSalary: BigDecimal,
    val hireDate: Instant,
    val departmentId: UUID?,
    val createdAt: Instant = Instant.now()
)