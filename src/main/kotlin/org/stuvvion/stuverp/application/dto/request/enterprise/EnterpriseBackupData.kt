package org.stuvvion.stuverp.application.dto.request.enterprise

import org.stuvvion.stuverp.core.enums.status.EntityStatus
import java.time.Instant

data class EnterpriseBackupData(
    val id: String,
    val enterpriseId: String,
    val description: String? = null,
    val backupPath: String,
    val size: Long,
    val status: EntityStatus = EntityStatus.PENDING,
    val includeData: Boolean = true,
    val includeSchema: Boolean = true,
    val createdAt: Instant,
    val completedAt: Instant? = null,
    val error: String? = null,
)