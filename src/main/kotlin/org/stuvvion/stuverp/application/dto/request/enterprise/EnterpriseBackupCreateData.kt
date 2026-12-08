package org.stuvvion.stuverp.application.dto.request.enterprise

import java.time.Instant

data class EnterpriseBackupCreateData(
    val enterpriseId: String,
    val description: String? = null,
    val backupPath: String,
    val includeData: Boolean = true,
    val includeSchema: Boolean = true,
    val createdAt: Instant,
)
