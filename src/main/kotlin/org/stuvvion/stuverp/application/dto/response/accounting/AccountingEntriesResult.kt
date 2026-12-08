package org.stuvvion.stuverp.application.dto.response.accounting

import org.stuvvion.stuverp.application.dto.response.validation.ValidationResult
import org.stuvvion.stuverp.core.enums.type.EntryPurpose

data class AccountingEntriesResult(
    val entries: List<AccountingEntry>,
    val purpose: EntryPurpose,
    val validation: ValidationResult,
    val confidence: Double
)
