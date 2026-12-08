package org.stuvvion.stuverp.application.dto.response.validation

import org.stuvvion.stuverp.core.enums.status.SeverityStatus

data class DataDiscrepancy(
    val field: String,
    val sourceAValue: String? = null,
    val sourceBValue: String? = null,
    val message: String,
    val severity: SeverityStatus
)
