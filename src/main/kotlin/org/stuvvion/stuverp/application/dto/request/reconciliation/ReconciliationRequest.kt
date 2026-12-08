package org.stuvvion.stuverp.application.dto.request.reconciliation

data class ReconciliationRequest(
    val documentId: String,
    val accountingEntryId: String?,
    val comments: String? = null
)