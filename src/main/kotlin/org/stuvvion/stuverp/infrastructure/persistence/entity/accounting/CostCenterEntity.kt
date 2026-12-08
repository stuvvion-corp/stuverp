package org.stuvvion.stuverp.infrastructure.persistence.entity.accounting

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.util.UUID

@Table("cost_centers")
data class CostCenterEntity(
    @Id val id: UUID,
    @Column("tenant_id")
    val tenantId: UUID,
    val name: String,
    val code: String,
    @Column("is_active")
    val isActive: Boolean = true,
    @Column("parent_id")
    val parentId: UUID? = null
)