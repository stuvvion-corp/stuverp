package org.stuvvion.stuverp.core.model.accounting

import java.util.UUID

data class AccountingPattern(
    val id: UUID? = null,
    val tenantId: UUID,
    val vendorName: String,
    val accountCode: String,
    val description: String?,
    val typicalAccounts: List<String>,
    val frequency: Int
)