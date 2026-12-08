package org.stuvvion.stuverp.application.dto.response.trade

data class DutyCalculation(
    val type: String,
    val base: Double,
    val rate: Double,
    val amount: Double,
    val exemption: Double = 0.0,
    val payable: Double
)