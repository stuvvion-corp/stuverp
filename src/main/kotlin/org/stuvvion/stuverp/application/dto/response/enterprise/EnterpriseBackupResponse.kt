package org.stuvvion.stuverp.application.dto.response.enterprise

import org.stuvvion.stuverp.core.enums.status.EntityStatus
import java.time.Instant

data class EnterpriseBackupResponse(
    val id: String,
    val enterpriseId: String,
    val backupPath: String,
    val status: EntityStatus,
    val size: Long,
    val createdAt: Instant,
)
