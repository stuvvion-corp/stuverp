package org.stuvvion.stuverp.core.service.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.stuvvion.stuverp.application.dto.request.models.ModelTrainingRequest
import org.stuvvion.stuverp.application.dto.request.predictions.PredictionRequest
import org.stuvvion.stuverp.application.dto.response.models.ModelTrainingResponse
import org.stuvvion.stuverp.application.dto.response.models.ProviderStats
import org.stuvvion.stuverp.application.dto.response.predictions.PredictionResponse
import org.stuvvion.stuverp.core.port.input.ai.*
import org.stuvvion.stuverp.core.port.output.ai.AIModelRepositoryPort
import org.stuvvion.stuverp.core.port.output.cache.CachePort
import org.stuvvion.stuverp.shared.util.CacheKeyGenerator
import java.time.Duration

@Service
class AIEngineService(
    private val repository: AIModelRepositoryPort,
    private val cache: CachePort,
    @Value("\${ai.cache.ttl:900}") private val predictTtl: Long,
    @Value("\${ai.stats.cache.ttl:120}") private val statsTtl: Long
) : TrainModelUseCase,
    PredictUseCase,
    GetModelStatsUseCase {

    private val logger = LoggerFactory.getLogger(AIEngineService::class.java)

    companion object {
        private const val PREDICT_PREFIX = "ai:predict"
        private const val STATS_PREFIX = "ai:stats"
    }

    @Transactional
    override suspend fun train(request: ModelTrainingRequest): ModelTrainingResponse {
        logger.info("Training model: ${request.modelType}")
        return repository.trainModel(request)
    }

    @Transactional(readOnly = true)
    override suspend fun predict(
        request: PredictionRequest
    ): PredictionResponse {

        val key = CacheKeyGenerator.generate(PREDICT_PREFIX, request)

        cache.get(key, PredictionResponse::class.java)?.let {
            return it
        }

        val result = repository.predict(request)

        cache.put(
            key,
            result,
            Duration.ofSeconds(predictTtl)
        )

        return result
    }

    @Transactional(readOnly = true)
    override suspend fun getProviderStats(): Flow<ProviderStats> {

        val key = STATS_PREFIX

        cache.getList(key, ProviderStats::class.java)?.let {
            return it.asFlow()
        }

        val stats = repository.getProviderStats().toList()

        cache.put(key, stats, Duration.ofSeconds(statsTtl))

        return stats.asFlow()
    }

}