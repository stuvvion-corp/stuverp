package org.stuvvion.stuverp.application.dto.response.reconciliation

import org.stuvvion.stuverp.application.dto.response.accounting.AccountingReconciliationResult

data class BatchReconciliationResult(
    val successful: List<AccountingReconciliationResult>,
    val failed: List<ReconciliationError>,
    val summary: ReconciliationSummary
)