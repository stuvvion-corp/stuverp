package org.stuvvion.stuverp.core.port.input.ai

import org.stuvvion.stuverp.application.dto.request.predictions.PredictionRequest
import org.stuvvion.stuverp.application.dto.response.predictions.PredictionResponse

interface PredictUseCase {
    suspend fun predict(request: PredictionRequest): PredictionResponse
}