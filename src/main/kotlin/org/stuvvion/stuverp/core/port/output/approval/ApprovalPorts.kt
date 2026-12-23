package org.stuvvion.stuverp.core.port.output.approval

import org.stuvvion.stuverp.core.model.approval.*
import java.time.Instant
import java.util.UUID

interface ApprovalRepositoryPort {
    suspend fun upsertRule(r: ApprovalRule)
    suspend fun rules(tenantId: UUID, documentType: String?): List<ApprovalRule>
    suspend fun deleteRule(tenantId: UUID, id: UUID): Boolean
    /** false si ya hay una solicitud PENDING para ese documento. */
    suspend fun insertRequest(r: ApprovalRequest): Boolean
    suspend fun request(tenantId: UUID, id: UUID, lock: Boolean): ApprovalRequest?
    suspend fun requests(tenantId: UUID, status: ApprovalStatus?, documentType: String?, limit: Int): List<ApprovalRequest>
    suspend fun latestFor(tenantId: UUID, documentType: String, documentId: UUID): ApprovalRequest?
    suspend fun decideStep(requestId: UUID, step: Int, by: UUID, decision: Decision, comment: String?, at: Instant)
    suspend fun setStatus(tenantId: UUID, id: UUID, status: ApprovalStatus)
}
