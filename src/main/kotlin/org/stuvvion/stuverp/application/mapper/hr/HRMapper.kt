package org.stuvvion.stuverp.application.mapper.hr

import org.stuvvion.stuverp.core.model.hr.AttendanceRecord
import org.stuvvion.stuverp.infrastructure.persistence.entity.hr.AttendanceRecordEntity

object HRMapper {
    fun toDomain(entity: AttendanceRecordEntity): AttendanceRecord = AttendanceRecord(
        id = entity.id,
        employeeId = entity.employeeId,
        checkIn = entity.checkIn,
        checkOut = entity.checkOut,
        latitude = entity.latitude,
        longitude = entity.longitude,
        ipAddress = entity.ipAddress,
        isLate = entity.isLate
    )

    fun toEntity(domain: AttendanceRecord): AttendanceRecordEntity = AttendanceRecordEntity(
        id = domain.id,
        employeeId = domain.employeeId,
        checkIn = domain.checkIn,
        checkOut = domain.checkOut,
        latitude = domain.latitude,
        longitude = domain.longitude,
        ipAddress = domain.ipAddress,
        isLate = domain.isLate
    )
}