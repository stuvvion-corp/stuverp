package org.stuvvion.stuverp.application.dto.response.validation

import org.stuvvion.stuverp.core.enums.status.CrossValidationStatus

data class CrossValidationResult(
    val matchStatus: CrossValidationStatus,
    val discrepancies: List<DataDiscrepancy>,
    val deviations: List<DataDiscrepancy>,
    val matchRate: Double,
    val overallValidationResult: ValidationResult,
    val confidenceScore: Double
)
