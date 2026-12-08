package org.stuvvion.stuverp.infrastructure.persistence.entity.pos

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("pos_sessions")
data class PosSessionEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id") val tenantId: UUID,
    @Column("cashier_id") val cashierId: UUID,
    @Column("opened_at") val openedAt: Instant = Instant.now(),
    @Column("closed_at") val closedAt: Instant? = null,
    @Column("initial_cash") val initialCash: BigDecimal,
    @Column("expected_cash") val expectedCash: BigDecimal = BigDecimal.ZERO,
    @Column("reported_cash") val reportedCash: BigDecimal? = null,
    @Column("discrepancy") val discrepancy: BigDecimal = BigDecimal.ZERO,
    @Column("status") val status: String = "OPEN"
)