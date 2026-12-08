package org.stuvvion.stuverp.application.rest

import kotlinx.coroutines.flow.Flow
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.models.ModelTrainingRequest
import org.stuvvion.stuverp.application.dto.request.predictions.PredictionRequest
import org.stuvvion.stuverp.application.dto.response.models.ModelTrainingResponse
import org.stuvvion.stuverp.application.dto.response.models.ProviderStats
import org.stuvvion.stuverp.application.dto.response.predictions.PredictionResponse
import org.stuvvion.stuverp.core.port.input.ai.GetModelStatsUseCase
import org.stuvvion.stuverp.core.port.input.ai.PredictUseCase
import org.stuvvion.stuverp.core.port.input.ai.TrainModelUseCase

@RestController
@RequestMapping("/api/v1/ai/models")
class AIModelController(
    private val trainModelUseCase: TrainModelUseCase,
    private val predictUseCase: PredictUseCase,
    private val getModelStatsUseCase: GetModelStatsUseCase
) {

    @PostMapping("/train")
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun train(
        @RequestBody request: ModelTrainingRequest
    ): ModelTrainingResponse =
        trainModelUseCase.train(request)

    @PostMapping("/predict")
    @ResponseStatus(HttpStatus.OK)
    suspend fun predict(
        @RequestBody request: PredictionRequest
    ): PredictionResponse =
        predictUseCase.predict(request)

    @GetMapping("/providers/stats")
    @ResponseStatus(HttpStatus.OK)
    suspend fun providerStats(): Flow<ProviderStats> =
        getModelStatsUseCase.getProviderStats()
}