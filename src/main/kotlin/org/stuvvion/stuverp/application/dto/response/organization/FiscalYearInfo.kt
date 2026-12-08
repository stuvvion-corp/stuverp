package org.stuvvion.stuverp.application.dto.response.organization

import org.stuvvion.stuverp.core.enums.status.AuditStatus

data class FiscalYearInfo(
    val year: Int,
    val totalRevenue: Double,
    val totalExpenses: Double,
    val netIncome: Double,
    val auditStatus: AuditStatus
)

