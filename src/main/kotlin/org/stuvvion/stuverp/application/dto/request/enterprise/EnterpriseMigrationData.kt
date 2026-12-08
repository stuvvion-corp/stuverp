package org.stuvvion.stuverp.application.dto.request.enterprise

import org.stuvvion.stuverp.core.enums.status.OperationStatus

data class EnterpriseMigrationData(
    val id: String,
    val enterpriseId: String,
    val version: String,
    val description: String,
    val script: String,
    val status: OperationStatus = OperationStatus.PENDING,
    val appliedAt: Long,
    val executionTime: Long,
    val errorMessage: String? = null,
    val checksum: String? = null,
)