package org.stuvvion.stuverp.application.dto.request.rbac

import java.util.UUID

data class AssignPermissionRequest(
    val permissionId: UUID
)