package org.stuvvion.stuverp.core.model.accounting

import java.util.UUID

data class CostCenter(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val code: String,
    val name: String,
    val isActive: Boolean = true,
    val parentId: UUID? = null
)