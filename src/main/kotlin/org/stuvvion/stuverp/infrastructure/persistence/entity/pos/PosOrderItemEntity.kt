package org.stuvvion.stuverp.infrastructure.persistence.entity.pos

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.util.UUID

@Table("pos_order_items")
data class PosOrderItemEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("order_id") val orderId: UUID,
    @Column("product_id") val productId: UUID,
    @Column("quantity") val quantity: BigDecimal,
    @Column("unit_price") val unitPrice: BigDecimal,
    @Column("tax_amount") val taxAmount: BigDecimal
)