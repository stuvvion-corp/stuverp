package org.stuvvion.stuverp.application.dto.response.company

import org.stuvvion.stuverp.application.dto.response.document.DateRange
import org.stuvvion.stuverp.application.dto.response.organization.FiscalYearInfo
import org.stuvvion.stuverp.application.dto.response.transaction.TransactionData
import java.time.Instant

data class CompanyHistory(
    val companyId: String,
    val fiscalYears: List<FiscalYearInfo> = emptyList(),
    val previousComplianceIssues: String? = null,
    val establishedDate: Instant? = null,
    val summary: String? = null
) {
    companion object {
        fun fromTransactions(
            companyId: String,
            transactions: List<TransactionData>,
            period: DateRange
        ): CompanyHistory {
            val totalRevenue = transactions.sumOf { it.amount }
            val summary = buildString {
                append("Analysis of ${transactions.size} transactions ")
                append("from ${period.start} to ${period.end}.")
                append("Total amount: $totalRevenue")
            }

            return CompanyHistory(
                companyId = companyId,
                fiscalYears = emptyList(),
                previousComplianceIssues = null,
                establishedDate = null,
                summary = summary
            )
        }
    }
}
