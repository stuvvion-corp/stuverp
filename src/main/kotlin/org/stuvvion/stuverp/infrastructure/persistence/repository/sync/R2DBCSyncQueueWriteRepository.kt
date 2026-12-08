package org.stuvvion.stuverp.infrastructure.persistence.repository.sync

import org.springframework.data.r2dbc.repository.Modifying
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.sync.QueuedDocumentEntity
import java.time.Instant
import java.util.UUID

interface R2DBCSyncQueueWriteRepository : CoroutineCrudRepository<QueuedDocumentEntity, UUID> {

    @Modifying
    @Query("""
        UPDATE queued_documents 
        SET status = :status, updated_at = :updatedAt 
        WHERE id = :id
    """)
    suspend fun updateStatus(id: UUID, status: String, updatedAt: Instant = Instant.now())

    @Modifying
    @Query("""
        UPDATE queued_documents 
        SET status     = :status,
            retry_count   = :retryCount,
            last_attempt  = :lastAttempt,
            error_message = :errorMessage,
            updated_at    = :updatedAt
        WHERE id = :id
    """)
    suspend fun updateAfterFailure(
        id: UUID,
        status: String,
        retryCount: Int,
        lastAttempt: Instant,
        errorMessage: String?,
        updatedAt: Instant = Instant.now()
    )

    @Modifying
    @Query("""
        UPDATE queued_documents 
        SET status = 'COMPLETED', updated_at = :updatedAt 
        WHERE id = :id
    """)
    suspend fun markCompleted(id: UUID, updatedAt: Instant = Instant.now())

    @Modifying
    @Query("""
        DELETE FROM queued_documents 
        WHERE status = 'COMPLETED' 
          AND updated_at < :olderThan
    """)
    suspend fun purgeCompleted(olderThan: Instant)
}