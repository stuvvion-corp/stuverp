package org.stuvvion.stuverp.core.port.input.finance

import java.time.LocalDate
import java.util.UUID

interface GetFinancialReportUseCase {
    suspend fun generateBalanceSheet(date: LocalDate, tenantId: UUID): Map<String, Any>
    suspend fun generateProfitAndLoss(from: LocalDate, to: LocalDate, tenantId: UUID): Map<String, Any>
}