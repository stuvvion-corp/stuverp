package org.stuvvion.stuverp.core.model.banking

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class BankTransaction(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val accountId: UUID,
    val statementId: UUID,
    val date: Instant,
    val description: String,
    val reference: String?,
    val amount: BigDecimal,
    val balance: BigDecimal,
    val reconciledInvoiceId: UUID? = null,
    val reconciledEntryId: UUID? = null
)