package org.stuvvion.stuverp.infrastructure.persistence.entity.operations

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.util.UUID

@Table("vendor_quotes")
data class VendorQuoteEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id")
    val tenantId: UUID,
    @Column("rfq_id")
    val rfqId: UUID,
    @Column("vendor_id")
    val vendorId: UUID,
    val amount: BigDecimal,
    @Column("delivery_days")
    val deliveryDays: Int,
    @Column("is_selected")
    val isSelected: Boolean = false
)