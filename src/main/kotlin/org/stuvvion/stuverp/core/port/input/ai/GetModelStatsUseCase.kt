package org.stuvvion.stuverp.core.port.input.ai

import kotlinx.coroutines.flow.Flow
import org.stuvvion.stuverp.application.dto.response.models.ProviderStats

interface GetModelStatsUseCase {
    suspend fun getProviderStats(): Flow<ProviderStats>
}