package org.stuvvion.stuverp.application.dto.response.tax

import org.stuvvion.stuverp.application.dto.response.compliance.ComplianceRisk

data class TaxComplianceAnalysis(
    val isCompliant: Boolean,
    val applicableTaxes: List<TaxDetail>,
    val requiredDocuments: List<String>,
    val risks: List<ComplianceRisk>,
    val confidence: Double
)
