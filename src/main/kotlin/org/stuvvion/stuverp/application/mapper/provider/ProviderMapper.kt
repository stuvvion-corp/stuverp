package org.stuvvion.stuverp.application.mapper.provider

import org.stuvvion.stuverp.application.dto.response.provider.ProviderData

object ProviderMapper {

    fun validateTaxId(taxId: String, country: String): Boolean {
        val cleanTaxId = taxId.replace(Regex("[^0-9Kk]"), "")

        return when (country.uppercase()) {
            "ECUADOR" -> validateEcuadorRuc(cleanTaxId)
            "COLOMBIA" -> cleanTaxId.length in 9..10
            "PERU" -> cleanTaxId.startsWith("10") || cleanTaxId.startsWith("20") && cleanTaxId.length == 11
            else -> cleanTaxId.isNotEmpty()
        }
    }

    private fun validateEcuadorRuc(ruc: String): Boolean {
        return ruc.length == 13 && ruc.endsWith("001")
    }

    fun toProviderInfo(provider: ProviderData): String {
        return "${provider.name} [${provider.documentNumber}]"
    }
}
