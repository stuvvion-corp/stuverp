package org.stuvvion.stuverp.core.model.sync

import org.stuvvion.stuverp.core.enums.status.SyncStatus
import org.stuvvion.stuverp.core.enums.type.SyncType
import java.time.Instant
import java.util.UUID

data class QueuedDocument(
    val id: UUID = UUID.randomUUID(),
    val documentId: UUID,
    val type: SyncType,
    val payload: String,
    val status: SyncStatus = SyncStatus.PENDING,
    val retryCount: Int = 0,
    val lastAttempt: Instant? = null,
    val errorMessage: String? = null,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)
