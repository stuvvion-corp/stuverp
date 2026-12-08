package org.stuvvion.stuverp.infrastructure.persistence.entity.banking

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("bank_transactions")
data class BankTransactionEntity(
    @Id val id: UUID,
    @Column("tenant_id")
    val tenantId: UUID,
    @Column("account_id")
    val accountId: UUID,
    @Column("statement_id")
    val statementId: UUID,
    val amount: BigDecimal,
    val description: String,
    val reference: String?,
    val balance: BigDecimal,
    @Column("reconciled_invoice_id")
    val reconciledInvoiceId: UUID? = null,
    @Column("reconciled_entry_id")
    val reconciledEntryId: UUID? = null,
    @Column("transaction_date")
    val transactionDate: Instant = Instant.now()
)