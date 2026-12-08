package org.stuvvion.stuverp.application.dto.response.compliance

import org.stuvvion.stuverp.application.dto.response.validation.ValidationError

data class ComplianceCheck(
    val isCompliant: Boolean,
    val riskScore: Double,
    val issues: List<String>?,
    val missingDocuments: List<String>,
    val validationErrors: List<ValidationError>,
    val warnings: List<ComplianceWarning>,
    val suggestedActions: List<String>
)
