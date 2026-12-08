package org.stuvvion.stuverp.application.dto.response.trade

data class CustomsCalculationResponse(
    val success: Boolean,
    val declaration: CustomsDeclaration? = null,
    val totalDuties: Double,
    val totalTaxes: Double,
    val totalPayable: Double,
    val breakdown: List<CalculationBreakdown>,
    val warnings: List<String>
)