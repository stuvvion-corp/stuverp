package org.stuvvion.stuverp.infrastructure.persistence.entity.invoice

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Table("invoices")
data class InvoiceEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("invoice_type") val invoiceType: String = "FACTURA",
    val establishment: String,
    @Column("emission_point") val emissionPoint: String,
    val sequential: String,
    @Column("access_key") val accessKey: String? = null,
    @Column("authorization_number") val authorizationNumber: String? = null,
    @Column("authorization_date") val authorizationDate: Instant? = null,
    val environment: String = "PRUEBAS",
    @Column("issuer_ruc") val issuerRuc: String,
    @Column("issuer_name") val issuerName: String,
    @Column("issuer_address") val issuerAddress: String,
    @Column("issuer_phone") val issuerPhone: String? = null,
    @Column("customer_id") val customerId: UUID,
    @Column("customer_identification_type") val customerIdentificationType: String,
    @Column("customer_tax_id") val customerTaxId: String,
    @Column("customer_name") val customerName: String,
    @Column("customer_email") val customerEmail: String? = null,
    @Column("customer_address") val customerAddress: String? = null,
    @Column("customer_phone") val customerPhone: String? = null,
    val currency: String = "USD",
    @Column("subtotal_0") val subtotal0: BigDecimal = BigDecimal.ZERO,
    @Column("subtotal_15") val subtotal15: BigDecimal = BigDecimal.ZERO,
    @Column("subtotal_12") val subtotal12: BigDecimal = BigDecimal.ZERO,
    @Column("subtotal_exempt") val subtotalExempt: BigDecimal = BigDecimal.ZERO,
    @Column("subtotal_no_object") val subtotalNoObject: BigDecimal = BigDecimal.ZERO,
    @Column("total_discount") val totalDiscount: BigDecimal = BigDecimal.ZERO,
    @Column("vat_amount") val vatAmount: BigDecimal = BigDecimal.ZERO,
    val total: BigDecimal,
    @Column("raw_xml") val rawXml: String? = null,
    @Column("sri_response") val sriResponse: String? = null,
    val status: String = "DRAFT",
    val notes: String? = null,
    @Column("created_at") val createdAt: Instant = Instant.now(),
    @Column("updated_at") val updatedAt: Instant = Instant.now()
)