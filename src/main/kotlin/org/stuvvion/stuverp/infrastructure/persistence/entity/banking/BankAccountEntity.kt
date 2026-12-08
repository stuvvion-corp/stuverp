package org.stuvvion.stuverp.infrastructure.persistence.entity.banking

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("bank_accounts")
data class BankAccountEntity(
    @Id val id: UUID,
    @Column("tenant_id")
    val tenantId: UUID,
    val name: String,
    @Column("account_number")
    val accountNumber: String,
    @Column("bank_name")
    val bankName: String,
    @Column("accounting_code")
    val accountingCode: String,
    val currency: String = "USD",
    @Column("created_at")
    val createdAt: Instant = Instant.now()
)