package org.stuvvion.stuverp.application.dto.response.accounting

import org.stuvvion.stuverp.application.dto.response.validation.CrossValidationResult
import org.stuvvion.stuverp.application.dto.response.invoice.InvoiceProcessingResult
import org.stuvvion.stuverp.core.enums.level.AutomationLevel

data class AccountingReconciliationResult(
    val extractedData: InvoiceProcessingResult,
    val reconciliation: AccountingReconciliation,
    val crossValidation: CrossValidationResult,
    val suggestedEntries: List<AccountingEntry>,
    val confidenceScore: Double,
    val automationLevel: AutomationLevel,
    val manualReviewRequired: Boolean = false
)