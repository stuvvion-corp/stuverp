package org.stuvvion.stuverp.application.dto.response.models

import java.time.Instant

data class ModelResult(
    val modelType: String,
    val aiProvider: String,
    val operation: String,
    val inputHash: String,
    val inputData: String?,
    val outputData: String,
    val confidence: Double,
    val processingTime: Long,
    val tokensUsed: Int? = null,
    val cost: Double? = null,
    val success: Boolean = true,
    val errorMessage: String? = null,
    val createdAt: Instant = Instant.now()
)