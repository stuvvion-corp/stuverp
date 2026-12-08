package org.stuvvion.stuverp.application.dto.request.email

data class ResendCreateDomainRequest(
    val name: String,
    val region: String = "us-east-1",
)