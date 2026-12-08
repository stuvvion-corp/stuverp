package org.stuvvion.stuverp.infrastructure.persistence.entity.operations

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("boms")
data class BomEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id")
    val tenantId: UUID,
    @Column("finished_product_id")
    val finishedProductId: UUID,
    val name: String,
    @Column("labor_cost_estimate")
    val laborCostEstimate: BigDecimal = BigDecimal.ZERO,
    @Column("overhead_cost_estimate")
    val overheadCostEstimate: BigDecimal = BigDecimal.ZERO,
    @Column("created_at")
    val createdAt: Instant = Instant.now()
)