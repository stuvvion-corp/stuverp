package org.stuvvion.stuverp.core.model.auth

import java.util.UUID

data class Role(
    val id: UUID,
    val tenantId: UUID?,
    val name: String,
    val description: String?,
    val permissions: List<Permission>,
    val isSystem: Boolean = true
) {
    init {
        require(isSystem == (tenantId == null)) {
            "System roles must have a null tenantId, and custom roles must belong to a tenant"
        }
    }
}