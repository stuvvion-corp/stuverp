package org.stuvvion.stuverp.core.model.hr

import java.time.Instant
import java.util.UUID

data class AttendanceRecord(
    val id: UUID = UUID.randomUUID(),
    val employeeId: UUID,
    val checkIn: Instant,
    val checkOut: Instant? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val ipAddress: String? = null,
    val isLate: Boolean = false
)