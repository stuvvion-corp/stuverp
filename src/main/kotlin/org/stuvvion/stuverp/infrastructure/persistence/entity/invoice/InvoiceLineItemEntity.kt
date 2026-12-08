package org.stuvvion.stuverp.infrastructure.persistence.entity.invoice

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.util.UUID

@Table("invoice_line_items")
data class InvoiceLineItemEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("invoice_id") val invoiceId: UUID,
    val description: String,
    val quantity: BigDecimal,
    @Column("unit_price") val unitPrice: BigDecimal,
    val discount: BigDecimal = BigDecimal.ZERO,
    @Column("tax_type") val taxType: String = "IVA_15",
    val subtotal: BigDecimal
)