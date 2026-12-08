package org.stuvvion.stuverp.application.dto.response.trade

data class TariffRestrictions(
    val isRestricted: Boolean,
    val requiresLicense: Boolean,
    val quotaLimits: QuotaLimits? = null,
    val embargoCountries: List<String> = emptyList(),
    val specialRequirements: List<String> = emptyList()
)