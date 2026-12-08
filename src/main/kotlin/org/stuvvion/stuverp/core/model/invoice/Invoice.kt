package org.stuvvion.stuverp.core.model.invoice

import org.stuvvion.stuverp.core.enums.SriEnvironment
import org.stuvvion.stuverp.core.enums.status.InvoiceStatus
import org.stuvvion.stuverp.core.enums.type.InvoiceType
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

data class Invoice(
    val id: UUID = UUID.randomUUID(),
    // SRI identifiers
    val invoiceType: InvoiceType = InvoiceType.INVOICE,
    val establishment: String,
    val emissionPoint: String,
    val sequential: String,
    val accessKey: String? = null,
    val authorizationNumber: String? = null,
    val authorizationDate: Instant? = null,
    val environment: SriEnvironment = SriEnvironment.TEST,
    // Issuer snapshot
    val issuerRuc: String,
    val issuerName: String,
    val issuerAddress: String,
    val issuerPhone: String? = null,
    // Customer snapshot
    val customerId: UUID,
    val customerIdentificationType: String,
    val customerTaxId: String,
    val customerName: String,
    val customerEmail: String? = null,
    val customerAddress: String? = null,
    val customerPhone: String? = null,
    // Amounts
    val currency: String = "USD",
    val subtotal0: BigDecimal = BigDecimal.ZERO,
    val subtotal15: BigDecimal = BigDecimal.ZERO,
    val subtotal12: BigDecimal = BigDecimal.ZERO,
    val subtotalExempt: BigDecimal = BigDecimal.ZERO,
    val subtotalNoObject: BigDecimal = BigDecimal.ZERO,
    val totalDiscount: BigDecimal = BigDecimal.ZERO,
    val vatAmount: BigDecimal = BigDecimal.ZERO,
    val total: BigDecimal,
    val lineItems: List<InvoiceLineItem> = emptyList(),
    val additionalInfo: Map<String, String> = emptyMap(),
    val status: InvoiceStatus = InvoiceStatus.DRAFT,
    val notes: String? = null,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)