package org.stuvvion.stuverp.core.service.accounting

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.port.input.finance.GetFinancialReportUseCase
import org.stuvvion.stuverp.core.service.gl.GlService
import java.time.LocalDate
import java.util.UUID

/** Reportes financieros calculados del libro mayor real (el tenant sale del token autenticado, no del parámetro). */
@Service
class FinancialReportService(private val gl: GlService) : GetFinancialReportUseCase {
    override suspend fun generateBalanceSheet(date: LocalDate, tenantId: UUID): Map<String, Any> =
        gl.balanceSheet(date).let { mapOf("date" to it.date, "assets" to it.assets, "liabilities" to it.liabilities, "equity" to it.equity, "currentResult" to it.currentResult, "balanced" to it.balanced) }

    override suspend fun generateProfitAndLoss(from: LocalDate, to: LocalDate, tenantId: UUID): Map<String, Any> =
        gl.incomeStatement(from, to).let { mapOf("from" to it.from, "to" to it.to, "income" to it.revenue, "expenses" to it.expenses, "netIncome" to it.netIncome) }
}
