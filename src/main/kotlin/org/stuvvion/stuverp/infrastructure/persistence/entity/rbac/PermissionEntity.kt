package org.stuvvion.stuverp.infrastructure.persistence.entity.rbac

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.util.UUID

@Table("permissions")
data class PermissionEntity(
    @Id val id: UUID? = null,
    val code: String,
    val name: String,
    val module: String,
    val description: String? = null,
    val isSystem: Boolean = false,
    val isActive: Boolean = true
)