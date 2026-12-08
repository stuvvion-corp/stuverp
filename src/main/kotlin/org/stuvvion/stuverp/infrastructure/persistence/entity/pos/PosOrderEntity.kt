package org.stuvvion.stuverp.infrastructure.persistence.entity.pos

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("pos_orders")
data class PosOrderEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("session_id") val sessionId: UUID,
    @Column("total_amount") val totalAmount: BigDecimal,
    @Column("discount_amount") val discountAmount: BigDecimal = BigDecimal.ZERO,
    @Column("payment_type") val paymentType: String,
    @Column("amount_paid") val amountPaid: BigDecimal,
    @Column("change_amount") val changeAmount: BigDecimal = BigDecimal.ZERO,
    @Column("timestamp") val timestamp: Instant = Instant.now(),
    @Column("is_sync_pending") val isSyncPending: Boolean = false
)