package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.ai.AiFeature
import org.stuvvion.stuverp.core.model.hr.ai.SuggestionStatus
import org.stuvvion.stuverp.core.service.hr.ai.AiPolicyCommand
import java.math.BigDecimal
import java.util.UUID

data class AiPolicyRequest(
    val enabled: Boolean,
    val features: Set<AiFeature> = emptySet(),
    val model: String? = null,
    val monthlyTokenLimit: Long,
    val userDailyTokenLimit: Long,
    val inputCostPerMTok: BigDecimal,
    val outputCostPerMTok: BigDecimal,
    val version: Long? = null,
) {
    fun toCommand() = AiPolicyCommand(enabled, features, model, monthlyTokenLimit, userDailyTokenLimit, inputCostPerMTok, outputCostPerMTok)
}

data class TrainingPlanRequest(val targetPositionId: UUID? = null)
data class PolicyQuestionRequest(val question: String)
data class SuggestionReviewRequest(val version: Long, val decision: SuggestionStatus, val editedContent: String? = null, val note: String? = null)
