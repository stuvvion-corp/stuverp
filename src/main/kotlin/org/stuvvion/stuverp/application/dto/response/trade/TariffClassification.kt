package org.stuvvion.stuverp.application.dto.response.trade

import org.stuvvion.stuverp.application.dto.response.classification.AlternativeClassification
import org.stuvvion.stuverp.core.enums.risk.LevelRisk
import java.time.Instant
import java.util.UUID

data class TariffClassification(
    val id: String = UUID.randomUUID().toString(),
    val productDescription: String,
    val tariffCode: String,
    val suggestedCategory: String,
    val accountingAccount: String,
    val taxCategory: String,
    val productCode: String,
    val tariffDescription: String,
    val confidence: Double,
    val countryOrigin: String,
    val countryDestination: String,
    val restrictions: TariffRestrictions? = null,
    val requiredDocuments: List<String> = emptyList(),
    val taxRate: Double? = null,
    val riskLevel: LevelRisk = LevelRisk.LOW,
    val alternatives: List<AlternativeClassification> = emptyList(),
    val legalReferences: List<String> = emptyList(),
    val lastUpdated: Instant = Instant.now()
)