package org.stuvvion.stuverp.core.model.hr

import java.math.BigDecimal
import java.time.LocalTime
import java.util.UUID

data class EmployeeShift(
    val id: UUID = UUID.randomUUID(),
    val name: String,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val toleranceMinutes: Int = 15,
    val latePenaltyAmount: BigDecimal = BigDecimal.ZERO
)