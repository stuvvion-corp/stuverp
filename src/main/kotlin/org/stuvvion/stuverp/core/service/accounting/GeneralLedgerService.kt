package org.stuvvion.stuverp.core.service.accounting

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.accounting.LedgerEntry
import java.math.BigDecimal
import java.util.*

/**
 * The heart of the Advanced Accounting system.
 * Manages the double-entry General Ledger (Libro Mayor).
 */
@Service
class GeneralLedgerService {
    private val logger = LoggerFactory.getLogger(GeneralLedgerService::class.java)

    /**
     * Posts a double-entry transaction to the ledger.
     * advanced accounting validation: sum(debit) MUST equal sum(credit).
     */
    fun postBalancedEntry(tenantId: UUID, entries: List<LedgerEntry>): UUID {
        val totalDebit = entries.sumOf { it.debit }
        val totalCredit = entries.sumOf { it.credit }
        
        if (totalDebit.compareTo(totalCredit) != 0) {
            val error = "Asiento contable descuadrado: Debe ($totalDebit) != Haber ($totalCredit)"
            logger.error("[ACCOUNTING-GL] $error")
            throw IllegalArgumentException(error)
        }

        val journalId = UUID.randomUUID()
        logger.info("[ACCOUNTING-GL] Posting balanced entry $journalId for Tenant $tenantId. Total: $totalDebit")
        
        // TODO: Persist to DB using R2DBCGeneralLedgerRepository
        return journalId
    }

    /**
     * Reverses an entry (Storno). In advanced accounting, entries are immutable,
     * so we create a symmetric entry with opposite signs.
     */
    fun reverseEntry(journalId: UUID, tenantId: UUID) {
        logger.info("[ACCOUNTING-GL] Reversing journal entry $journalId")
        // Implementation: Fetch entries, flip Debit/Credit, and post new balanced entry
    }
}
