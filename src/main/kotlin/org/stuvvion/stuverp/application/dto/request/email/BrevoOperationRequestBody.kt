package org.stuvvion.stuverp.application.dto.request.email

data class BrevoOperationRequestBody(
    val to: List<BrevoEmailField>,
    val templateId: Long
)