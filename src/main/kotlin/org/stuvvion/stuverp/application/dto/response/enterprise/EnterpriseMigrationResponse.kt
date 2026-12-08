package org.stuvvion.stuverp.application.dto.response.enterprise

import org.stuvvion.stuverp.core.enums.status.OperationStatus

data class EnterpriseMigrationResponse(
    val id: String,
    val enterpriseId: String,
    val version: String,
    val status: OperationStatus,
    val appliedAt: Long,
)
