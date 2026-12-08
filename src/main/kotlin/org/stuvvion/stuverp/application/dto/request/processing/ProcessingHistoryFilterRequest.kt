package org.stuvvion.stuverp.application.dto.request.processing

import java.time.Instant

data class ProcessingHistoryFilterRequest(
    val companyId: String,
    val startDate: Instant?,
    val endDate: Instant?
)