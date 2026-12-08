package org.stuvvion.stuverp.infrastructure.persistence.entity.accounting

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.util.UUID

@Table("accounting_patterns")
data class AccountingPatternEntity(
    @Id val id: UUID? = null,
    @Column("tenant_id")
    val tenantId: UUID,
    @Column("vendor_name")
    val vendorName: String,
    @Column("account_code")
    val accountCode: String,
    val description: String?,
    @Column("typical_accounts")
    val typicalAccounts: String,
    val frequency: Int
)