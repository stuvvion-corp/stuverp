package org.stuvvion.stuverp.core.model.workflow

import java.math.BigDecimal
import java.util.*

enum class WorkflowDocumentType { INVOICE, PAYMENT, EXPENSE }
enum class ApprovalStatus { PENDING, APPROVED, REJECTED }

/**
 * SAP-style Approval Workflow.
 * Defines thresholds and authorization levels for critical documents.
 */
data class ApprovalWorkflow(
    val id: UUID = UUID.randomUUID(),

    val documentType: WorkflowDocumentType,
    val thresholdAmount: BigDecimal, // Only trigger if amount > threshold
    val requiredRole: String,         // Role required to authorize (e.g., ROLE_MANAGER)
    val isActive: Boolean = true
)

data class ApprovalRequest(
    val id: UUID = UUID.randomUUID(),

    val documentId: UUID,
    val documentType: WorkflowDocumentType,
    val status: ApprovalStatus = ApprovalStatus.PENDING,
    val requesterId: UUID,
    val approverId: UUID? = null,
    val comments: String? = null
)
