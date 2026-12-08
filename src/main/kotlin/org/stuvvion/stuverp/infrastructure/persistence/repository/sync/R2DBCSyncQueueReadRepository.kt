package org.stuvvion.stuverp.infrastructure.persistence.repository.sync

import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.kotlin.CoroutineCrudRepository
import org.stuvvion.stuverp.infrastructure.persistence.entity.sync.QueuedDocumentEntity
import java.util.UUID

interface R2DBCSyncQueueReadRepository : CoroutineCrudRepository<QueuedDocumentEntity, UUID> {

    @Query("""
        SELECT * FROM queued_documents 
        WHERE status IN ('PENDING', 'FAILED') 
          AND retry_count < :maxRetries 
        ORDER BY created_at ASC 
        LIMIT :limit
    """)
    suspend fun findRetryable(maxRetries: Int, limit: Int): List<QueuedDocumentEntity>

    @Query("""
        SELECT * FROM queued_documents 
        WHERE status = 'PENDING' 
        ORDER BY created_at ASC 
        LIMIT :limit
    """)
    suspend fun findPending(limit: Int): List<QueuedDocumentEntity>

    @Query("""
        SELECT * FROM queued_documents 
        WHERE document_id = :documentId
    """)
    suspend fun findByDocumentId(documentId: UUID): QueuedDocumentEntity?

    @Query("""
        SELECT COUNT(*) FROM queued_documents 
        WHERE status = 'FAILED' 
          AND retry_count >= :maxRetries
    """)
    suspend fun countDeadLetters(maxRetries: Int): Long
}