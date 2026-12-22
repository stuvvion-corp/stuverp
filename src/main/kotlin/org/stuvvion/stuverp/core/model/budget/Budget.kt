package org.stuvvion.stuverp.core.model.budget

import org.stuvvion.stuverp.core.enums.type.AccountType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.util.UUID

enum class BudgetStatus { DRAFT, APPROVED }
data class Budget(val id: UUID, val tenantId: UUID, val name: String, val year: Int, val status: BudgetStatus, val createdBy: UUID, val approvedBy: UUID?)
data class BudgetLine(val accountCode: String, val month: Int, val amount: BigDecimal)

/** Ejecución acumulada (enero hasta el mes pedido). [favorable]: ingreso ≥ presupuesto o gasto ≤ presupuesto. [executionPct] es null si el presupuesto es cero. */
data class ExecutionRow(val code: String, val name: String, val type: AccountType, val budget: BigDecimal, val actual: BigDecimal, val variance: BigDecimal, val executionPct: BigDecimal?, val favorable: Boolean)
data class BudgetExecution(val budgetId: UUID, val year: Int, val throughMonth: Int, val rows: List<ExecutionRow>, val budgetRevenue: BigDecimal, val actualRevenue: BigDecimal, val budgetExpense: BigDecimal, val actualExpense: BigDecimal)

/** Proyección mensual de caja a partir de vencimientos. NO incluye nómina ni gastos recurrentes sin factura: es una proyección parcial y se rotula así. */
data class CashFlowMonth(val month: YearMonth, val opening: BigDecimal, val inflows: BigDecimal, val outflows: BigDecimal, val closing: BigDecimal)
data class CashFlowProjection(val openingCash: BigDecimal, val months: List<CashFlowMonth>, val overdueReceivables: BigDecimal, val overduePayables: BigDecimal,
    val disclaimer: String = "Proyección parcial por vencimientos de cartera y de proveedores; no incluye nómina, impuestos ni gastos sin factura. Lo vencido se asume cobrado/pagado en el primer mes.")

object BudgetRules {
    fun pct(actual: BigDecimal, budget: BigDecimal): BigDecimal? = if (budget.signum() == 0) null else actual.divide(budget, 4, RoundingMode.HALF_UP)
    fun favorable(type: AccountType, actual: BigDecimal, budget: BigDecimal) = if (type == AccountType.REVENUE) actual >= budget else actual <= budget
}
