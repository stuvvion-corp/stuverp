package org.stuvvion.stuverp.application.dto.response.transaction

import org.stuvvion.stuverp.core.enums.risk.LevelRisk

data class SuspiciousTransaction(
    val transactionId: String,
    val riskLevel: LevelRisk,
    val reasons: List<String>,
    val suggestedActions: List<String>
)
