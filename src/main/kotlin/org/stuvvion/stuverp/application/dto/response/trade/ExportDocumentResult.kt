package org.stuvvion.stuverp.application.dto.response.trade

import org.stuvvion.stuverp.application.dto.response.compliance.ComplianceCheck
import org.stuvvion.stuverp.application.dto.response.invoice.InvoiceProcessingResult
import org.stuvvion.stuverp.core.enums.risk.LevelRisk
import java.time.Instant

data class ExportDocumentResult(
    val documentData: InvoiceProcessingResult,
    val tariffClassifications: List<TariffClassification>,
    val complianceCheck: ComplianceCheck,
    val requiredDocuments: List<String>,
    val alerts: List<ExportAlert>,
    val rawText: String,
    val riskLevel: LevelRisk,
    val processingTime: Long = 0L,
    val aiProvider: String = "Unknown",
    val timestamp: Instant = Instant.now()
)