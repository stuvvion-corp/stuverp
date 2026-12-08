package org.stuvvion.stuverp.application.dto.request.trade

data class TariffSearchRequest(
    val productDescription: String,
    val countryOrigin: String,
    val countryDestination: String,
    val includeRestrictions: Boolean = true,
    val includeRates: Boolean = true,
    val language: String = "es"
)