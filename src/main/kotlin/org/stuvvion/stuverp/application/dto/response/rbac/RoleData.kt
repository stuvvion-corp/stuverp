package org.stuvvion.stuverp.application.dto.response.rbac

import org.stuvvion.stuverp.core.model.auth.Role

data class RoleData(
    val id: String,
    val name: String,
    val description: String?,
    val permissionIds: Set<String> = emptySet(),
    val tenantId: String? = null
) {
    companion object {
        fun fromEntity(roleEntity: Role): RoleData {
            return RoleData(
                id = roleEntity.id.toString(),
                name = roleEntity.name,
                description = roleEntity.description,
                permissionIds = roleEntity.permissions.map { it.id.toString() }.toSet()
            )
        }
    }
}