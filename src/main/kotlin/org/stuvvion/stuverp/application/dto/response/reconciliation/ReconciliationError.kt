package org.stuvvion.stuverp.application.dto.response.reconciliation

data class ReconciliationError(
    val documentIndex: Int,
    val documentType: String,
    val error: String
)