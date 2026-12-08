package org.stuvvion.stuverp.application.dto.response.accounting

import org.stuvvion.stuverp.core.enums.type.AccountingType
import org.stuvvion.stuverp.core.enums.type.LedgerBook
import java.time.Instant

data class AccountingEntry(
    val entryId: String,
    val journalId: String,
    val ledgerBook: LedgerBook,
    val type: List<AccountingType>,
    val accountCode: String,
    val accountName: String? = null,
    val debit: Double = 0.0,
    val credit: Double = 0.0,
    val currency: String,
    val amount: Double,
    val foreignAmount: Double? = null,
    val exchangeRate: Double = 1.0,
    val postingDate: String,
    val transactionDate: String,
    val reference: String? = null,
    val description: String? = null,
    val dimensions: AccountingDimension? = null,
    val provenance: String? = null,
    val confidence: Double = 1.0,
    val createdAt: Instant,
    val createdBy: String? = null
)
