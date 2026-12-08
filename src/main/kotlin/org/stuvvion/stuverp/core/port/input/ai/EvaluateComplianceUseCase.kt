package org.stuvvion.stuverp.core.port.input.ai

import org.stuvvion.stuverp.core.ai.model.ComplianceRiskResult

interface EvaluateComplianceUseCase {
    suspend fun evaluate(financialData: String): ComplianceRiskResult
}