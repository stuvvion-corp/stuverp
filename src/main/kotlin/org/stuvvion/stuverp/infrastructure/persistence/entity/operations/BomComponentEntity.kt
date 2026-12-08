package org.stuvvion.stuverp.infrastructure.persistence.entity.operations

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.util.UUID

@Table("bom_components")
data class BomComponentEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("bom_id")
    val bomId: UUID,
    @Column("raw_product_id")
    val rawProductId: UUID,
    val quantity: BigDecimal,
    @Column("unit_of_measure")
    val unitOfMeasure: String
)