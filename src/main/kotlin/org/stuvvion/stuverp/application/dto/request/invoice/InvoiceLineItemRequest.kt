package org.stuvvion.stuverp.application.dto.request.invoice

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.stuvvion.stuverp.core.enums.type.TaxType
import java.math.BigDecimal

data class InvoiceLineItemRequest(
    @field:NotBlank
    @field:Size(max = 300)
    val description: String,
    @field:NotNull
    @field:DecimalMin("0.01")
    val quantity: BigDecimal,
    @field:NotNull
    @field:DecimalMin("0.00")
    val unitPrice: BigDecimal,
    @field:DecimalMin("0.00")
    val discount: BigDecimal = BigDecimal.ZERO,
    val taxType: TaxType = TaxType.IVA_15,
    @field:NotNull
    val vatRateCode: Int = 4
){
    val subtotal: BigDecimal
        get() = unitPrice.multiply(quantity).subtract(discount)
}