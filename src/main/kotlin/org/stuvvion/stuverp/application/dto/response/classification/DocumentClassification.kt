package org.stuvvion.stuverp.application.dto.response.classification

import org.stuvvion.stuverp.core.enums.level.ConfidentialityLevel
import org.stuvvion.stuverp.core.enums.level.UrgencyLevel

data class DocumentClassification(
    val documentType: String,
    val subType: String? = null,
    val urgency: UrgencyLevel,
    val retentionPeriod: Int? = null,
    val confidentiality: ConfidentialityLevel,
    val requiredActions: List<String> = emptyList(),
    val confidence: Double
)
