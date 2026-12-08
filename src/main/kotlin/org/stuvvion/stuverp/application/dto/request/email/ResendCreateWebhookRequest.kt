package org.stuvvion.stuverp.application.dto.request.email

data class ResendCreateWebhookRequest(
    val endpoint: String,
    val events: List<String>,
)