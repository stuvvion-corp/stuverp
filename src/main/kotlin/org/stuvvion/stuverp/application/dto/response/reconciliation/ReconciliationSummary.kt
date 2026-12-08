package org.stuvvion.stuverp.application.dto.response.reconciliation

data class ReconciliationSummary(
    val totalDocuments: Int,
    val reconciled: Int,
    val failed: Int,
    val automationRate: Double
)