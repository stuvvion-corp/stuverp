package org.stuvvion.stuverp.infrastructure.persistence.entity.rbac

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.util.UUID

@Table("roles")
data class RoleEntity(
    @Id val id: UUID? = null,
    @Column("tenant_id")
    val tenantId: UUID? = null,
    val name: String,
    val description: String? = null,
    @Column("is_system")
    val isSystem: Boolean = false,
    @Column("is_active")
    val isActive: Boolean = true
)