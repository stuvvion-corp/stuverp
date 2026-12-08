package org.stuvvion.stuverp.application.dto.request.invoice

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.stuvvion.stuverp.core.enums.type.InvoiceType
import java.math.BigDecimal
import java.util.UUID

data class InvoiceCreateRequest(

    val invoiceType: InvoiceType = InvoiceType.INVOICE,

    @field:NotBlank @field:Size(min = 3, max = 3)
    val establishment: String = "001",

    @field:NotBlank @field:Size(min = 3, max = 3)
    val emissionPoint: String = "001",

    @field:NotNull
    val customerId: UUID,

    @field:NotBlank
    val customerIdentificationType: String,

    @field:NotBlank @field:Size(max = 20)
    val customerTaxId: String,

    @field:NotBlank @field:Size(max = 200)
    val customerName: String,

    @field:Email
    val customerEmail: String? = null,

    @field:Size(max = 300)
    val customerAddress: String? = null,

    @field:Size(max = 20)
    val customerPhone: String? = null,

    @field:NotEmpty(message = "At least one line item is required")
    @field:Valid
    val lineItems: List<InvoiceLineItemRequest>,

    val notes: String? = null,
    val additionalInfo: Map<String, String> = emptyMap()
) {
    val total: BigDecimal
        get() = lineItems.sumOf { it.subtotal }
}