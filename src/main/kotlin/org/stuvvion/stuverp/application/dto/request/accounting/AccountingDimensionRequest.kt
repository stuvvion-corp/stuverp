package org.stuvvion.stuverp.application.dto.request.accounting

data class AccountingDimensionRequest(
    val costCenter: String? = null,
    val projectCode: String? = null,
    val department: String? = null,
    val custom: Map<String, String> = emptyMap()
)
