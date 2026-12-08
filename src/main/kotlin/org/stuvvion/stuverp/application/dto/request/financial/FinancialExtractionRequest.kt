package org.stuvvion.stuverp.application.dto.request.financial

data class FinancialExtractionRequest(
    val documentId: String,
    val content: String
)