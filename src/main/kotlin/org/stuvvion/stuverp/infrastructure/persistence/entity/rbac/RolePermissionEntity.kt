// RolePermissionEntity.kt
package org.stuvvion.stuverp.infrastructure.persistence.entity.rbac

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.util.UUID

@Table("role_permissions")
data class RolePermissionEntity(
    @Id val id: UUID? = null,
    val roleId: UUID,
    val permissionId: UUID
)