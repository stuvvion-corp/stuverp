package org.stuvvion.stuverp.application.dto.request.organization

data class BusinessDataValidationRequest(
    val companyName: String,
    val taxId: String,
    val country: String,
    val dataType: String
)
