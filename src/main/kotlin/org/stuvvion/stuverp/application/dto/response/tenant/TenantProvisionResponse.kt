package org.stuvvion.stuverp.application.dto.response.tenant

import java.util.UUID

data class TenantProvisionResponse(
    val tenantId: UUID,
    val message: String
)