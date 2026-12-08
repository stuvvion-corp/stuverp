package org.stuvvion.stuverp.application.dto.request.sales

import java.time.LocalDate

data class SalesQueryRequest(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val category: String? = null,
    val minAmount: Double? = null
)