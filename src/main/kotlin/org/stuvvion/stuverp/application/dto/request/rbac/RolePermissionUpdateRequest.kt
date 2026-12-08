package org.stuvvion.stuverp.application.dto.request.rbac

import java.util.UUID

data class RolePermissionUpdateRequest(
    val roleId: UUID,
    val permissionIds: Set<UUID>,
    val action: String
)
