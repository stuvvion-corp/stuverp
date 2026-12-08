package org.stuvvion.stuverp.infrastructure.persistence.entity.management

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("business_kpis")
data class BusinessKPIEntity(
    @Id val id: UUID,
    val name: String,
    val kpiValue: BigDecimal,
    val measuredAt: Instant
)