package org.stuvvion.stuverp.infrastructure.persistence.entity.operations

import org.springframework.data.annotation.Id
import org.springframework.data.annotation.Version
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("production_orders")
data class ProductionOrderEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id") val tenantId: UUID,
    @Column("bom_id") val bomId: UUID,
    @Column("quantity_to_produce") val quantityToProduce: BigDecimal,
    val status: String,
    @Column("start_date") val startDate: Instant? = null,
    @Column("completion_date") val completionDate: Instant? = null,
    @Version val version: Long? = null
)