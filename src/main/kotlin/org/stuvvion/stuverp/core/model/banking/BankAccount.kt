package org.stuvvion.stuverp.core.model.banking

import java.util.UUID

data class BankAccount(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val name: String,
    val accountNumber: String,
    val bankName: String,
    val accountingCode: String,
    val currency: String = "USD"
)