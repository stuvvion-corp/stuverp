package org.stuvvion.stuverp.infrastructure.persistence.entity.sync

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import org.stuvvion.stuverp.core.enums.status.SyncStatus
import org.stuvvion.stuverp.core.enums.type.SyncType
import org.stuvvion.stuverp.core.model.sync.QueuedDocument
import java.time.Instant
import java.util.UUID

@Table("queued_documents")
data class QueuedDocumentEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("document_id") val documentId: UUID,
    val type: String,
    val payload: String,
    val status: String = SyncStatus.PENDING.name,
    @Column("retry_count") val retryCount: Int = 0,
    @Column("last_attempt") val lastAttempt: Instant? = null,
    @Column("error_message") val errorMessage: String? = null,
    @Column("created_at") val createdAt: Instant = Instant.now(),
    @Column("updated_at") val updatedAt: Instant = Instant.now()
) {
    fun toDomain() = QueuedDocument(
        id = id,
        documentId = documentId,
        type = SyncType.valueOf(type),
        payload = payload,
        status = SyncStatus.valueOf(status),
        retryCount = retryCount,
        lastAttempt = lastAttempt,
        errorMessage = errorMessage,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromDomain(d: QueuedDocument) = QueuedDocumentEntity(
            id = d.id,
            documentId = d.documentId,
            type = d.type.name,
            payload = d.payload,
            status = d.status.name,
            retryCount = d.retryCount,
            lastAttempt = d.lastAttempt,
            errorMessage = d.errorMessage,
            createdAt = d.createdAt,
            updatedAt = d.updatedAt
        )
    }
}