package org.stuvvion.stuverp.core.service.hr

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.AttendanceRecord
import org.stuvvion.stuverp.core.port.input.hr.ManageAttendanceUseCase
import org.stuvvion.stuverp.core.port.output.hr.AttendanceRepositoryPort
import java.time.Instant
import java.util.*

@Service
class AttendanceService(
    private val attendanceRepo: AttendanceRepositoryPort
) : ManageAttendanceUseCase {

    override suspend fun punchIn(employeeId: UUID, lat: Double?, lon: Double?, ip: String): UUID {
        val record = AttendanceRecord(
            id = UUID.randomUUID(),
            employeeId = employeeId,
            checkIn = Instant.now(),
            latitude = lat,
            longitude = lon,
            ipAddress = ip
        )
        attendanceRepo.save(record)
        return record.id
    }

    override suspend fun punchOut(recordId: UUID): Boolean {
        val record = attendanceRepo.findById(recordId) ?: return false
        val updated = record.copy(checkOut = Instant.now())
        attendanceRepo.save(updated)
        return true
    }
}