package org.stuvvion.stuverp.application.dto.request.reconciliation

import java.util.UUID

data class BatchReconciliationRequest(
    val operationId: UUID = UUID.randomUUID(),
    val documentIds: List<String>,
    val targetPeriod: String,
    val options: Map<String, Any> = emptyMap()
)