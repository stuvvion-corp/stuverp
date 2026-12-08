package org.stuvvion.stuverp.application.dto.request.hr

import jakarta.validation.constraints.NotNull

data class AttendancePunchRequest(
    @field:NotNull(message = "Employee ID is mandatory")
    val employeeId: java.util.UUID,
    val lat: Double?,
    val lon: Double?
)