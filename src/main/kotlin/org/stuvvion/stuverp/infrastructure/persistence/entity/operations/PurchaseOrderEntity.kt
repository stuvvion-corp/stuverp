package org.stuvvion.stuverp.infrastructure.persistence.entity.operations

import org.springframework.data.annotation.Id
import org.springframework.data.annotation.Version
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("purchase_orders")
data class PurchaseOrderEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id") val tenantId: UUID,
    @Column("vendor_id") val vendorId: UUID,
    @Column("source_quote_id") val sourceQuoteId: UUID? = null,
    @Column("total_amount") val totalAmount: BigDecimal,
    val status: String = "DRAFT",
    @Column("created_at") val createdAt: Instant = Instant.now(),
    @Version val version: Long? = null
)