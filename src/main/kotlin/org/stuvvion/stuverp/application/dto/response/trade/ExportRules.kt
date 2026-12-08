package org.stuvvion.stuverp.application.dto.response.trade

data class ExportRules(
    val originCountry: String,
    val destinationCountry: String,
    val isTradeAllowed: Boolean,
    val requiredDocuments: List<String>,
    val restrictions: List<String>,
    val taxTreaties: List<String>
)