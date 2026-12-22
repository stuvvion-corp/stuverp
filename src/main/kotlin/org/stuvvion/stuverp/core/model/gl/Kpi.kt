package org.stuvvion.stuverp.core.model.gl

import org.stuvvion.stuverp.core.enums.type.AccountType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** Indicadores financieros calculados solo desde el libro mayor. Razones nulas cuando el denominador es cero (no se inventan valores). */
data class FinancialKpis(
    val from: LocalDate, val to: LocalDate,
    val revenue: BigDecimal, val costOfSales: BigDecimal, val operatingExpenses: BigDecimal, val grossProfit: BigDecimal, val netIncome: BigDecimal,
    val grossMargin: BigDecimal?, val netMargin: BigDecimal?,
    val cash: BigDecimal, val receivables: BigDecimal, val inventory: BigDecimal, val currentAssets: BigDecimal, val currentLiabilities: BigDecimal,
    val workingCapital: BigDecimal, val currentRatio: BigDecimal?, val quickRatio: BigDecimal?, val debtRatio: BigDecimal?,
    val inventoryTurnover: BigDecimal?, val balanced: Boolean,
)

object KpiRules {
    private fun ratio(n: BigDecimal, d: BigDecimal): BigDecimal? = if (d.signum() == 0) null else n.divide(d, 4, RoundingMode.HALF_UP)

    /** [period] = movimientos del rango (resultados); [asOf] = saldos acumulados a la fecha final (balance). Las cuentas padre no son imputables: sumar por prefijo no duplica. */
    fun financial(from: LocalDate, to: LocalDate, period: TrialBalance, asOf: TrialBalance): FinancialKpis {
        fun sum(tb: TrialBalance, type: AccountType, prefix: String) = tb.rows.filter { it.type == type && it.code.startsWith(prefix) }.fold(BigDecimal.ZERO) { a, r -> a + r.balance }
        val revenue = sum(period, AccountType.REVENUE, "")
        val cogs = sum(period, AccountType.EXPENSE, "5.1")
        val opex = sum(period, AccountType.EXPENSE, "5.2")
        val expenses = sum(period, AccountType.EXPENSE, "")
        val gross = revenue - cogs; val net = revenue - expenses
        val ca = sum(asOf, AccountType.ASSET, "1.1"); val cl = sum(asOf, AccountType.LIABILITY, "2.1")
        val inv = sum(asOf, AccountType.ASSET, "1.1.4")
        val assets = sum(asOf, AccountType.ASSET, ""); val liabilities = sum(asOf, AccountType.LIABILITY, "")
        return FinancialKpis(
            from, to, revenue, cogs, opex, gross, net, ratio(gross, revenue), ratio(net, revenue),
            sum(asOf, AccountType.ASSET, "1.1.1"), sum(asOf, AccountType.ASSET, "1.1.2"), inv, ca, cl, ca - cl,
            ratio(ca, cl), ratio(ca - inv, cl), ratio(liabilities, assets), ratio(cogs, inv), asOf.balanced && period.balanced,
        )
    }
}
