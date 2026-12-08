package org.stuvvion.stuverp.application.dto.request.finance

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.math.BigDecimal

data class FixedAssetRegisterRequest(

    @field:NotBlank(message = "Asset name is required")
    val name: String,
    @field:NotNull
    @field:DecimalMin("0.01")
    val purchasePrice: BigDecimal,
    @field:DecimalMin("0.00")
    val residualValue: BigDecimal = BigDecimal.ZERO,
    @field:NotNull
    @field:Min(1)
    val usefulLifeMonths: Int
)