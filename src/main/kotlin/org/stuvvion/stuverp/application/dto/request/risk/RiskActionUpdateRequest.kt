package org.stuvvion.stuverp.application.dto.request.risk

data class RiskActionUpdateRequest(
    val targetId: String,
    val actionTaken: String,
    val notes: String,
    val internalAuditorId: String
)