package org.stuvvion.stuverp.application.mapper.accounting

import org.stuvvion.stuverp.application.dto.response.validation.ValidationResult
import org.stuvvion.stuverp.application.dto.request.accounting.AccountingDimensionRequest
import org.stuvvion.stuverp.application.dto.request.accounting.AccountPatternRequest
import org.stuvvion.stuverp.application.dto.response.accounting.*
import org.stuvvion.stuverp.application.dto.response.invoice.InvoiceData
import org.stuvvion.stuverp.core.enums.type.*
import java.time.Instant
import kotlin.math.abs

object AccountingMapper {

    fun toDimension(request: AccountingDimensionRequest): AccountingDimension {
        return AccountingDimension(
            costCenter = request.costCenter,
            projectCode = request.projectCode,
            department = request.department,
            custom = request.custom
        )
    }

    fun toPattern(request: AccountPatternRequest): AccountingPattern {
        return AccountingPattern(
            vendorName = request.vendorName,
            accountCode = request.accountCode,
            description = request.description,
            typicalAccounts = request.typicalAccounts,
            frequency = 1
        )
    }

    fun fromInvoiceToEntries(invoice: InvoiceData): AccountingEntriesResult {
        return AccountingEntriesResult(
            entries = emptyList(),
            purpose = EntryPurpose.INVOICE_POSTING,
            validation = ValidationResult(isValid = true),
            confidence = 1.0
        )
    }

    fun toAccountingEntries(journal: JournalEntry): List<AccountingEntry> {
        return journal.lines.mapIndexed { idx, line ->
            val baseDebit = line.debit?.baseAmount ?: 0.0
            val baseCredit = line.credit?.baseAmount ?: 0.0
            val signedBaseAmount = baseDebit - baseCredit
            val signedForeign = (line.debit?.amount ?: 0.0) - (line.credit?.amount ?: 0.0)

            AccountingEntry(
                entryId = "${journal.id}-$idx",
                journalId = journal.id,
                ledgerBook = journal.ledger,
                type = if (signedBaseAmount >= 0) listOf(AccountingType.DEBIT) else listOf(AccountingType.CREDIT),
                accountCode = line.accountCode,
                accountName = line.accountName ?: line.description,
                debit = if (signedBaseAmount >= 0) signedBaseAmount else 0.0,
                credit = if (signedBaseAmount < 0) -signedBaseAmount else 0.0,
                currency = line.debit?.currency ?: line.credit?.currency ?: "",
                amount = abs(signedForeign),
                foreignAmount = if ((line.debit?.exchangeRateToBase ?: line.credit?.exchangeRateToBase ?: 1.0) != 1.0) signedForeign else null,
                exchangeRate = line.debit?.exchangeRateToBase ?: line.credit?.exchangeRateToBase ?: 1.0,
                postingDate = journal.date.toString(),
                transactionDate = journal.date.toString(),
                reference = journal.reference,
                description = line.description ?: journal.description,
                dimensions = AccountingDimension.fromMap(line.dimensions),
                provenance = journal.provenance["source"],
                confidence = journal.provenance["confidence"]?.toDoubleOrNull() ?: 1.0,
                createdAt = Instant.now(),
                createdBy = journal.createdBy
            )
        }
    }
}
