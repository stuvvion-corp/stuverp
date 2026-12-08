package org.stuvvion.stuverp.core.port.input.ai

import org.stuvvion.stuverp.application.dto.request.models.ModelTrainingRequest
import org.stuvvion.stuverp.application.dto.response.models.ModelTrainingResponse

interface TrainModelUseCase {
    suspend fun train(request: ModelTrainingRequest): ModelTrainingResponse
}