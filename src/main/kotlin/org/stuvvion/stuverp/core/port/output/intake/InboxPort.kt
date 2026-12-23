package org.stuvvion.stuverp.core.port.output.intake

import java.time.Instant
import java.util.UUID

enum class InboxKind { SALES_INVOICE, PURCHASE_INVOICE, CREDIT_NOTE, WITHHOLDING, UNKNOWN }
enum class InboxStatus { IMPORTED, ALREADY_IMPORTED, DUPLICATE_FILE, NEEDS_REVIEW, FAILED }

data class InboxEntry(val id: UUID, val tenantId: UUID, val sha256: String, val fileName: String, val kind: InboxKind, val status: InboxStatus,
                      val detail: String?, val createdBy: UUID, val createdAt: Instant)

interface InboxRepositoryPort {
    suspend fun insert(e: InboxEntry)
    /** Entrada IMPORTED/ALREADY_IMPORTED de ese archivo (por hash), si existe. */
    suspend fun importedBySha(tenantId: UUID, sha256: String): InboxEntry?
    suspend fun recent(tenantId: UUID, status: InboxStatus?, limit: Int): List<InboxEntry>
}
