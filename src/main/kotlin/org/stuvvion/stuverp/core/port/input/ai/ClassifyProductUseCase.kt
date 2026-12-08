package org.stuvvion.stuverp.core.port.input.ai

import org.stuvvion.stuverp.core.ai.model.ProductClassificationResult

interface ClassifyProductUseCase {
    suspend fun classify(description: String): ProductClassificationResult
}