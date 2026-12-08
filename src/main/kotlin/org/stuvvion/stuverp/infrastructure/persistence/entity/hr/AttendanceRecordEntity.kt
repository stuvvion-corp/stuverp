package org.stuvvion.stuverp.infrastructure.persistence.entity.hr

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("attendance_records")
data class AttendanceRecordEntity(
    @Id val id: UUID,
    val employeeId: UUID,
    val checkIn: Instant,
    val checkOut: Instant?,
    val latitude: Double?,
    val longitude: Double?,
    val ipAddress: String?,
    val isLate: Boolean = false
)
