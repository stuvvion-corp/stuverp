package org.stuvvion.stuverp.infrastructure.persistence.entity.company

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.util.UUID

@Table("companies")
data class CompanyEntity(
    @Id val id: UUID? = null,
    @Column("legal_name")
    val legalName: String,
    @Column("tax_id")
    val taxId: String,
    val address: String?,
    @Column("is_active")
    val isActive: Boolean = true
)
