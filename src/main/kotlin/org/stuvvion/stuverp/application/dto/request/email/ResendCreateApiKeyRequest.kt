package org.stuvvion.stuverp.application.dto.request.email

data class ResendCreateApiKeyRequest(
    val name: String,
    val permission: String = "full_access",
    val domain_id: String? = null,
)