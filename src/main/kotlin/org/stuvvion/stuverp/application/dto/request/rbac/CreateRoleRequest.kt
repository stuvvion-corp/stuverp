package org.stuvvion.stuverp.application.dto.request.rbac

data class CreateRoleRequest(
    val name: String,
    val description: String?,
    val permissionIds: Set<String> = emptySet()
)
