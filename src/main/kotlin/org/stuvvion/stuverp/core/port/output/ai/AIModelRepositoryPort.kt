package org.stuvvion.stuverp.core.port.output.ai

import org.stuvvion.stuverp.application.dto.request.models.ModelTrainingRequest
import org.stuvvion.stuverp.application.dto.request.predictions.PredictionRequest
import org.stuvvion.stuverp.application.dto.response.models.*
import org.stuvvion.stuverp.application.dto.response.predictions.PredictionResponse

interface AIModelRepositoryPort {

    suspend fun trainModel(request: ModelTrainingRequest): ModelTrainingResponse

    suspend fun predict(request: PredictionRequest): PredictionResponse

    suspend fun saveResult(result: ModelResult)

    suspend fun getProviderStats(): List<ProviderStats>
}