package org.stuvvion.stuverp.application.dto.response.metrics

import org.stuvvion.stuverp.core.enums.risk.LevelRisk

data class InventoryAlert(
    val product: String,
    val risk: LevelRisk,
    val message: String,
    val suggestedAction: String? = null,
    val estimatedImpact: Double? = null
)

