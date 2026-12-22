package org.stuvvion.stuverp.core.model.gl

import org.stuvvion.stuverp.core.enums.type.AccountType
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

sealed class GlException(message: String) : RuntimeException(message)
class GlForbiddenException(message: String) : GlException(message)
class GlNotFoundException(message: String) : GlException(message)
class GlConflictException(message: String) : GlException(message)
class GlValidationException(message: String) : GlException(message)

data class GlAccount(
    val id: UUID, val tenantId: UUID, val code: String, val name: String, val type: AccountType,
    val parentId: UUID?, val level: Int, val postable: Boolean, val active: Boolean,
)

data class JournalLine(val accountId: UUID, val debit: BigDecimal, val credit: BigDecimal, val description: String? = null, val costCenterId: UUID? = null)

data class JournalEntry(
    val id: UUID, val tenantId: UUID, val number: Long, val date: LocalDate, val description: String,
    val source: String, val sourceRef: String?, val reversalOf: UUID?, val createdBy: UUID, val createdAt: Instant,
    val lines: List<JournalLine>,
)

enum class PeriodStatus { OPEN, CLOSED }

/** Suma de débitos y créditos de una cuenta en un rango. */
data class AccountTotals(val accountId: UUID, val debit: BigDecimal, val credit: BigDecimal)
data class LedgerLine(val entryId: UUID, val number: Long, val date: LocalDate, val description: String, val debit: BigDecimal, val credit: BigDecimal)

data class TrialBalanceRow(val code: String, val name: String, val type: AccountType, val debit: BigDecimal, val credit: BigDecimal, val balance: BigDecimal)
data class TrialBalance(val from: LocalDate?, val to: LocalDate, val rows: List<TrialBalanceRow>, val totalDebit: BigDecimal, val totalCredit: BigDecimal) {
    val balanced get() = totalDebit.compareTo(totalCredit) == 0
}
data class BalanceSheet(
    val date: LocalDate, val assets: BigDecimal, val liabilities: BigDecimal, val equity: BigDecimal,
    /** Resultado acumulado del período aún no cerrado a patrimonio (ingresos − gastos). */
    val currentResult: BigDecimal,
) { val balanced get() = assets.compareTo(liabilities + equity + currentResult) == 0 }
data class IncomeStatement(val from: LocalDate, val to: LocalDate, val revenue: BigDecimal, val expenses: BigDecimal) {
    val netIncome get() = revenue - expenses
}
