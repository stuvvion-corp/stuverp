package org.stuvvion.stuverp.infrastructure.persistence.entity.finance

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Table("fixed_assets")
data class FixedAssetEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id") val tenantId: UUID,
    val name: String,
    @Column("purchase_price") val purchasePrice: BigDecimal,
    @Column("purchase_date") val purchaseDate: LocalDate,
    @Column("residual_value") val residualValue: BigDecimal = BigDecimal.ZERO,
    @Column("useful_life_months") val usefulLifeMonths: Int,
    @Column("accumulated_depreciation") val accumulatedDepreciation: BigDecimal = BigDecimal.ZERO,
    @Column("last_depreciation_date") val lastDepreciationDate: LocalDate? = null,
    val status: String = "ACTIVE",
    @Column("created_at") val createdAt: Instant = Instant.now(),
    @Column("updated_at") val updatedAt: Instant = Instant.now()
)