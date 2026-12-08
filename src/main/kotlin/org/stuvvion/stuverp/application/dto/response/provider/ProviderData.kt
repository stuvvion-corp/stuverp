package org.stuvvion.stuverp.application.dto.response.provider

data class ProviderData(
    val id: String,
    val name: String,
    val documentType: String,
    val documentNumber: String,
    val address: String?,
    val email: String?,
    val phone: String?
)