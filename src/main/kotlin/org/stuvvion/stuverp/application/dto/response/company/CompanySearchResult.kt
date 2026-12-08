package org.stuvvion.stuverp.application.dto.response.company

import org.stuvvion.stuverp.core.enums.status.CustomsStatus

data class CompanySearchResult(
    val companyName: String,
    val country: String,
    val status: CustomsStatus = CustomsStatus.UNKNOWN,
    val taxId: String?,
    val registrationDate: String?,
    val sources: List<String>,
    val confidence: Double
) {
    companion object {
        fun empty(): CompanySearchResult {
            return CompanySearchResult(
                companyName = "",
                country = "",
                status = CustomsStatus.UNKNOWN,
                taxId = null,
                registrationDate = null,
                sources = emptyList(),
                confidence = 0.0
            )
        }
    }
}