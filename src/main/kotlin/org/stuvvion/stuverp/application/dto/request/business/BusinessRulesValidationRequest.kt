package org.stuvvion.stuverp.application.dto.request.business

data class BusinessRulesValidationRequest(
    val companyId: String,
    val documentType: String,
    val payload: Map<String, Any>
)